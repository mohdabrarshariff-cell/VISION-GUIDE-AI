package com.example.visionguideai

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.objects.DetectedObject
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/** What a processor can do to talk to the screen, the voice and the vibrator. */
interface GuideSink {
    fun say(text: String, kind: Speaker.Kind, key: String)
    fun show(text: String)
    fun buzz(ms: Long)
    fun isUpright(): Boolean
}

interface FrameProcessor {
    val intervalMs: Long
    /** Runs on the camera thread. May block (it waits for ML Kit). */
    fun process(bitmap: Bitmap)
    fun close()
}

private val GENERIC_LABELS = setOf(
    "room", "pattern", "line", "rectangle", "design", "material property", "textile", "tints and shades",
    "metal", "plastic", "wood", "floor", "flooring", "wall", "ceiling", "interior design", "building",
    "tile", "fixture", "sky", "grass", "font", "text", "product", "gadget", "technology", "electronic device"
)

private fun zoneOf(x: Float, width: Float): Int = when {
    x < width / 3f -> 0
    x < 2f * width / 3f -> 1
    else -> 2
}

private fun nameOf(labeler: com.google.mlkit.vision.label.ImageLabeler, bitmap: Bitmap, box: Rect): String? {
    val l = max(0, box.left)
    val t = max(0, box.top)
    val r = min(bitmap.width, box.right)
    val b = min(bitmap.height, box.bottom)
    if (r - l < 40 || b - t < 40) return null
    return try {
        val crop = Bitmap.createBitmap(bitmap, l, t, r - l, b - t)
        val labels = Tasks.await(labeler.process(InputImage.fromBitmap(crop, 0)))
        labels.firstOrNull { it.text.lowercase() !in GENERIC_LABELS }?.text?.lowercase()
    } catch (e: Exception) {
        null
    }
}

// ---------------------------------------------------------------- Walking guide
class WalkingGuide(private val sink: GuideSink) : FrameProcessor {
    override val intervalMs = Config.GUIDE_INTERVAL_MS

    private val objectDetector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .build()
    )
    private val faceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .build()
    )
    private val labeler = ImageLabeling.getClient(
        ImageLabelerOptions.Builder().setConfidenceThreshold(0.6f).build()
    )

    private val history = Array(3) { ArrayDeque<Boolean>() }
    private var blockerName = "Obstacle"
    private var blockerNameAt = 0L
    private var lastBuzz = 0L

    private class Zone(var texture: Float, var flat: Float)

    private fun analyseZones(g: Gray): Array<Zone> {
        val sum = FloatArray(3)
        val flat = IntArray(3)
        val count = IntArray(3)
        val y0 = (g.h * 0.30f).toInt().coerceAtLeast(1)
        val y1 = (g.h * 0.95f).toInt().coerceAtMost(g.h - 1)
        for (y in y0 until y1) {
            for (x in 1 until g.w - 1) {
                val gx = Math.abs(g.px[y * g.w + x + 1] - g.px[y * g.w + x - 1])
                val gy = Math.abs(g.px[(y + 1) * g.w + x] - g.px[(y - 1) * g.w + x])
                val grad = gx + gy
                val z = x * 3 / g.w
                sum[z] += grad.toFloat()
                count[z]++
                if (grad < Config.FLAT_GRADIENT) flat[z]++
            }
        }
        return Array(3) { z ->
            val n = max(1, count[z])
            Zone(sum[z] / n, flat[z].toFloat() / n)
        }
    }

    override fun process(bitmap: Bitmap) {
        if (!sink.isUpright()) {
            sink.say("Hold the phone upright, at chest height.", Speaker.Kind.INFO, "upright")
            sink.show("Hold the phone upright")
            return
        }
        val gray = FrameUtils.gray(bitmap, 64)
        if (gray.mean() < Config.MIN_BRIGHTNESS) {
            sink.say("It is too dark. Please add light.", Speaker.Kind.INFO, "dark")
            sink.show("Too dark to guide you")
            return
        }
        val zones = analyseZones(gray)
        val image = InputImage.fromBitmap(bitmap, 0)
        val objects: List<DetectedObject> = try { Tasks.await(objectDetector.process(image)) } catch (e: Exception) { emptyList() }
        val faces: List<Face> = try { Tasks.await(faceDetector.process(image)) } catch (e: Exception) { emptyList() }
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val now = SystemClock.elapsedRealtime()

        val frameBlocked = BooleanArray(3)
        for (z in 0..2) {
            if (zones[z].flat >= Config.WALL_FLAT_FRACTION && zones[z].texture <= Config.WALL_MEAN_GRADIENT) frameBlocked[z] = true
        }
        var blocker: DetectedObject? = null
        var blockerArea = 0f
        for (o in objects) {
            val b = o.boundingBox
            val heightFrac = b.height() / h
            val areaFrac = (b.width() * b.height()) / (w * h)
            if (heightFrac < Config.CLOSE_BOX_HEIGHT && areaFrac < Config.CLOSE_BOX_AREA) continue
            for (z in 0..2) {
                val zl = z * w / 3f
                val zr = (z + 1) * w / 3f
                val overlap = min(b.right.toFloat(), zr) - max(b.left.toFloat(), zl)
                if (overlap > 0.4f * (w / 3f)) {
                    frameBlocked[z] = true
                    if (z == 1 && areaFrac > blockerArea) { blocker = o; blockerArea = areaFrac }
                }
            }
        }

        val smooth = BooleanArray(3)
        for (z in 0..2) {
            val q = history[z]
            q.addLast(frameBlocked[z])
            if (q.size > 4) q.removeFirst()
            smooth[z] = q.count { it } >= 3
        }

        // 1. Something ahead: tell the user which way to go
        if (smooth[1]) {
            val steer = when {
                !smooth[0] && (smooth[2] || zones[0].texture >= zones[2].texture) -> "Keep left."
                !smooth[2] -> "Keep right."
                else -> "Stop."
            }
            if (blocker != null && now - blockerNameAt > 2000) {
                blockerName = nameOf(labeler, bitmap, blocker.boundingBox)?.replaceFirstChar { it.uppercase() } ?: "Obstacle"
                blockerNameAt = now
            }
            val what = if (blocker != null) "$blockerName ahead" else "Wall ahead"
            val arrow = when (steer) {
                "Keep left." -> "KEEP LEFT"
                "Keep right." -> "KEEP RIGHT"
                else -> "STOP"
            }
            sink.show("$arrow\n$what")
            sink.say("$what. $steer", Speaker.Kind.ALERT, "center-$what-$steer")
            if (now - lastBuzz > 1500) { sink.buzz(250); lastBuzz = now }
            return
        }

        // 2. People
        val focal = w / (2f * tan(Math.toRadians(Config.CAMERA_HFOV_DEG / 2.0)).toFloat())
        var nearest: Face? = null
        var nearestD = 99f
        for (f in faces) {
            val d = focal * Config.FACE_WIDTH_METERS / max(1, f.boundingBox.width())
            if (d < nearestD) { nearest = f; nearestD = d }
        }
        if (nearest != null && nearestD <= Config.PERSON_MAX_DISTANCE_M) {
            val z = zoneOf(nearest.boundingBox.exactCenterX(), w)
            val where = when (z) { 0 -> "on your left"; 2 -> "on your right"; else -> "ahead" }
            val half = Math.round(nearestD * 2f) / 2f
            val dist = if (half % 1f == 0f) {
                "${half.toInt()} " + (if (half.toInt() == 1) "meter" else "meters")
            } else "$half meters"
            val msg = "Person $where, $dist."
            sink.show("PERSON\n$msg")
            val kind = if (z == 1 && nearestD < 1.5f) Speaker.Kind.ALERT else Speaker.Kind.INFO
            sink.say(msg, kind, "person-$z")
            return
        }

        // 3. Something on one side only
        if (smooth[0] != smooth[2]) {
            val side = if (smooth[0]) "left" else "right"
            sink.show("Obstacle on your $side")
            sink.say("Obstacle on your $side.", Speaker.Kind.INFO, "side-$side")
            return
        }
        sink.show("Path looks clear")
    }

    override fun close() {
        objectDetector.close()
        faceDetector.close()
        labeler.close()
    }
}

// ---------------------------------------------------------------- Find objects
class ObjectFinder(private val sink: GuideSink) : FrameProcessor {
    override val intervalMs = Config.OBJECT_INTERVAL_MS

    private val objectDetector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .build()
    )
    private val labeler = ImageLabeling.getClient(
        ImageLabelerOptions.Builder().setConfidenceThreshold(0.6f).build()
    )
    private val streak = HashMap<String, Int>()
    private val spokenAt = HashMap<String, Long>()
    private var lastSomething = SystemClock.elapsedRealtime()

    private class Found(val name: String, val where: String)

    override fun process(bitmap: Bitmap) {
        val image = InputImage.fromBitmap(bitmap, 0)
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val now = SystemClock.elapsedRealtime()
        val objects: List<DetectedObject> = try { Tasks.await(objectDetector.process(image)) } catch (e: Exception) { emptyList() }
        val found = ArrayList<Found>()
        for (o in objects.sortedByDescending { it.boundingBox.width() * it.boundingBox.height() }.take(3)) {
            val name = nameOf(labeler, bitmap, o.boundingBox) ?: continue
            val z = zoneOf(o.boundingBox.exactCenterX(), w)
            var where = when (z) { 0 -> "on your left"; 2 -> "on your right"; else -> "ahead" }
            if (o.boundingBox.height() / h >= Config.CLOSE_BOX_HEIGHT) where += ", close"
            found.add(Found(name, where))
        }
        if (found.isEmpty()) {
            try {
                val labels = Tasks.await(labeler.process(image))
                val top = labels.firstOrNull { it.confidence >= 0.75f && it.text.lowercase() !in GENERIC_LABELS }
                if (top != null) found.add(Found(top.text.lowercase(), "ahead"))
            } catch (e: Exception) { }
        }

        val names = found.map { it.name }.toSet()
        for (n in names) streak[n] = (streak[n] ?: 0) + 1
        streak.keys.retainAll(names)

        if (found.isEmpty()) {
            sink.show("Looking...")
            if (now - lastSomething > 12000) {
                sink.say("I can't see anything clear. Move the camera slowly.", Speaker.Kind.INFO, "nothing")
                lastSomething = now
            }
            return
        }
        lastSomething = now
        sink.show(found.joinToString("\n") { it.name.replaceFirstChar { c -> c.uppercase() } + ", " + it.where })
        val ready = found.filter { (streak[it.name] ?: 0) >= 2 && now - (spokenAt[it.name] ?: 0L) > 8000 }.take(2)
        if (ready.isNotEmpty()) {
            ready.forEach { spokenAt[it.name] = now }
            val text = ready.joinToString(". ") { it.name.replaceFirstChar { c -> c.uppercase() } + ", " + it.where } + "."
            sink.say(text, Speaker.Kind.REPLY, "obj-" + ready.joinToString { it.name })
        }
    }

    override fun close() {
        objectDetector.close()
        labeler.close()
    }
}

// ---------------------------------------------------------------- Read text
class TextReader(private val sink: GuideSink) : FrameProcessor {
    override val intervalMs = Config.TEXT_INTERVAL_MS

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var candidate = ""
    private var stable = 0
    private var lastSpoken = ""
    private var lastSpokenAt = 0L
    private var lastSeenText = SystemClock.elapsedRealtime()

    private fun clean(s: String) = s.replace(Regex("\\s+"), " ").trim()

    private fun similar(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val sa = a.lowercase().split(" ").toSet()
        val sb = b.lowercase().split(" ").toSet()
        val inter = sa.intersect(sb).size.toFloat()
        val union = sa.union(sb).size.toFloat()
        return union > 0 && inter / union >= 0.6f
    }

    override fun process(bitmap: Bitmap) {
        val now = SystemClock.elapsedRealtime()
        val text = try {
            clean(Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0))).text)
        } catch (e: Exception) { "" }
        if (text.length < 8) {
            sink.show("Point the camera at some text")
            if (now - lastSeenText > 10000) {
                sink.say("I can't see any text. Move closer and add light.", Speaker.Kind.INFO, "notext")
                lastSeenText = now
            }
            stable = 0
            return
        }
        lastSeenText = now
        if (similar(text, candidate)) stable++ else { candidate = text; stable = 1 }
        sink.show(text.take(300))
        if (stable >= 2 && (!similar(text, lastSpoken) || now - lastSpokenAt > 30000)) {
            lastSpoken = text
            lastSpokenAt = now
            sink.say(text.take(400), Speaker.Kind.REPLY, "text")
        }
    }

    override fun close() { recognizer.close() }
}

// ---------------------------------------------------------------- Indian rupee notes
class CurrencyReader(private val sink: GuideSink) : FrameProcessor {
    override val intervalMs = Config.TEXT_INTERVAL_MS

    private val latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val devanagari = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    private val denominations = setOf(10, 20, 50, 100, 200, 500, 2000)
    private val numeralLine = Regex("^[^0-9A-Z]*(?:RS\\.?|\u20B9|INR)?\\s*([0-9]{1,4})\\s*(?:/-)?[^0-9A-Z]*$")

    private val windowText = ArrayDeque<Map<Int, Int>>()
    private val windowColor = ArrayDeque<Int?>()
    private var lastAnnounced = -1
    private var lastAnnouncedAt = 0L
    private var lastHint = SystemClock.elapsedRealtime()

    private fun wordsToDenominations(text: String, phrases: List<Pair<String, Int>>): List<Int> {
        var s = text.replace(Regex("\\s+"), " ")
        val out = ArrayList<Int>()
        for ((phrase, d) in phrases) {
            if (s.contains(phrase)) { out.add(d); s = s.replace(phrase, " ") }
        }
        return out
    }

    private val englishPhrases = listOf(
        "TWO THOUSAND" to 2000, "FIVE HUNDRED" to 500, "TWO HUNDRED" to 200,
        "ONE HUNDRED" to 100, "HUNDRED RUPEES" to 100, "FIFTY RUPEES" to 50,
        "TWENTY RUPEES" to 20, "TEN RUPEES" to 10
    )
    private val hindiPhrases = listOf(
        "\u0926\u094B \u0939\u095C\u093E\u0930" to 2000, "\u0926\u094B \u0939\u091C\u093E\u0930" to 2000,
        "\u092A\u093E\u0901\u091A \u0938\u094C" to 500, "\u092A\u093E\u0902\u091A \u0938\u094C" to 500,
        "\u0926\u094B \u0938\u094C" to 200, "\u0938\u094C \u0930\u0941\u092A\u092F\u0947" to 100,
        "\u0938\u094C \u0930\u0941\u092A\u090F" to 100, "\u092A\u091A\u093E\u0938 \u0930\u0941\u092A\u092F\u0947" to 50,
        "\u092C\u0940\u0938 \u0930\u0941\u092A\u092F\u0947" to 20, "\u0926\u0938 \u0930\u0941\u092A\u092F\u0947" to 10
    )

    /** Weak colour hint: typical dominant colour of each Indian note. Tune in Config / here after testing. */
    private fun colourHint(bitmap: Bitmap): Int? {
        var r = 0L; var g = 0L; var b = 0L; var n = 0
        val x0 = (bitmap.width * 0.25f).toInt(); val x1 = (bitmap.width * 0.75f).toInt()
        val y0 = (bitmap.height * 0.25f).toInt(); val y1 = (bitmap.height * 0.75f).toInt()
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val p = bitmap.getPixel(x, y)
                r += Color.red(p); g += Color.green(p); b += Color.blue(p); n++
                x += 8
            }
            y += 8
        }
        if (n == 0) return null
        val hsv = FloatArray(3)
        Color.RGBToHSV((r / n).toInt(), (g / n).toInt(), (b / n).toInt(), hsv)
        val h = hsv[0]; val s = hsv[1]; val v = hsv[2]
        return when {
            s < 0.10f && v in 0.35f..0.80f -> 500
            h in 15f..35f && s in 0.25f..0.75f && v < 0.65f -> 10
            h in 36f..58f && s > 0.25f -> 200
            h in 60f..105f && s > 0.15f -> 20
            h in 165f..205f && s > 0.15f -> 50
            h in 245f..290f && s > 0.08f -> 100
            h in 291f..335f && s > 0.15f -> 2000
            else -> null
        }
    }

    override fun process(bitmap: Bitmap) {
        val now = SystemClock.elapsedRealtime()
        val image = InputImage.fromBitmap(bitmap, 0)
        val frame = HashMap<Int, Int>()
        fun add(d: Int, points: Int) { frame[d] = (frame[d] ?: 0) + points }

        try {
            val result = Tasks.await(latin.process(image))
            val upper = result.text.uppercase()
            wordsToDenominations(upper, englishPhrases).forEach { add(it, 3) }
            for (block in result.textBlocks) for (line in block.lines) {
                var t = line.text.uppercase().trim()
                if (t.length <= 6) t = t.replace('O', '0')
                val m = numeralLine.matchEntire(t) ?: continue
                val d = m.groupValues[1].toIntOrNull() ?: continue
                if (d !in denominations) continue
                val big = (line.boundingBox?.height() ?: 0) > bitmap.height * 0.05f
                add(d, if (big) 2 else 1)
            }
        } catch (e: Exception) { }
        try {
            val hi = Tasks.await(devanagari.process(image)).text
            wordsToDenominations(hi, hindiPhrases).forEach { add(it, 3) }
        } catch (e: Exception) { }

        windowText.addLast(frame)
        windowColor.addLast(colourHint(bitmap))
        if (windowText.size > Config.CURRENCY_WINDOW) { windowText.removeFirst(); windowColor.removeFirst() }

        val textTotal = HashMap<Int, Int>()
        val framesSeen = HashMap<Int, Int>()
        for (f in windowText) for ((d, p) in f) {
            textTotal[d] = (textTotal[d] ?: 0) + p
            framesSeen[d] = (framesSeen[d] ?: 0) + 1
        }
        val total = HashMap<Int, Int>(textTotal)
        for (c in windowColor) if (c != null) total[c] = (total[c] ?: 0) + 1

        val ranked = total.entries.sortedByDescending { it.value }
        val top = ranked.firstOrNull()
        val second = if (ranked.size > 1) ranked[1].value else 0
        if (top != null) sink.show("Checking note... " + top.key)
        else sink.show("Hold the note flat, 20 to 30 cm away")

        if (top != null &&
            top.value >= Config.CURRENCY_DECIDE_SCORE &&
            top.value >= second + 2 &&
            (textTotal[top.key] ?: 0) >= Config.CURRENCY_TEXT_MIN &&
            (framesSeen[top.key] ?: 0) >= 2
        ) {
            val d = top.key
            if (!(d == lastAnnounced && now - lastAnnouncedAt < 6000)) {
                lastAnnounced = d
                lastAnnouncedAt = now
                sink.show("\u20B9$d note")
                sink.say("This is a $d rupee note.", Speaker.Kind.REPLY, "cur-$d")
            }
            windowText.clear(); windowColor.clear()
            lastHint = now
            return
        }
        if (now - lastHint > 10000) {
            sink.say("I can't read the note yet. Hold it flat, closer, in good light.", Speaker.Kind.INFO, "curhint")
            lastHint = now
        }
    }

    override fun close() {
        latin.close()
        devanagari.close()
    }
}
