package com.example.visionguideai

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.widget.Button
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

class DetectionActivity : ComponentActivity(), GuideSink, SensorEventListener {
    private lateinit var previewView: PreviewView
    private lateinit var statusView: TextView
    private lateinit var resultView: TextView
    private lateinit var pauseButton: Button
    private lateinit var voice: ContinuousListener
    private lateinit var speaker: Speaker
    private lateinit var processor: FrameProcessor
    private lateinit var mode: String
    private val handler = Handler(Looper.getMainLooper())
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private var cameraProvider: ProcessCameraProvider? = null
    private val vibrator by lazy { getSystemService(Vibrator::class.java) }
    @Volatile private var paused = false
    @Volatile private var upright = true
    private var visible = false
    private var lastRun = 0L

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else statusView.text = "Camera permission denied. Enable it in Android settings."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detection)
        previewView = findViewById(R.id.cameraPreview)
        statusView = findViewById(R.id.detectionStatus)
        resultView = findViewById(R.id.detectionResult)
        pauseButton = findViewById(R.id.pauseDetectionButton)
        resultView.textSize = 22f

        mode = intent.getStringExtra("mode") ?: "Walking guide"
        processor = when {
            mode.contains("Read", ignoreCase = true) -> TextReader(this)
            mode.contains("Currency", ignoreCase = true) -> CurrencyReader(this)
            mode.contains("Find", ignoreCase = true) -> ObjectFinder(this)
            else -> WalkingGuide(this)
        }
        findViewById<TextView>(R.id.detectionTitle).text = mode

        voice = ContinuousListener(this) { text, isFinal -> if (isFinal) handleVoice(text) }
        speaker = Speaker(this) { speaking -> if (speaking) voice.stop() else resumeVoiceSoon() }

        pauseButton.setOnClickListener { setPaused(!paused) }
        findViewById<Button>(R.id.stopDetectionButton).setOnClickListener { finish() }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else cameraPermission.launch(Manifest.permission.CAMERA)
    }

    override fun onStart() {
        super.onStart()
        visible = true
        WakeWordService.screenStarted()
        val sm = getSystemService(SENSOR_SERVICE) as SensorManager
        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        handler.postDelayed({ if (visible) voice.start() }, 2500)
    }

    override fun onStop() {
        visible = false
        voice.stop()
        (getSystemService(SENSOR_SERVICE) as SensorManager).unregisterListener(this)
        WakeWordService.screenStopped()
        super.onStop()
    }

    // ---- phone orientation: wall guidance only makes sense when the phone is held upright
    override fun onSensorChanged(event: SensorEvent?) {
        val e = event ?: return
        val cos = (Math.abs(e.values[1]) / 9.81f).coerceIn(0f, 1f)
        upright = Math.toDegrees(Math.acos(cos.toDouble())) < 45.0
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ---- GuideSink (used by the processors)
    override fun say(text: String, kind: Speaker.Kind, key: String) { speaker.say(text, kind, key) }

    /** Colour-codes the guidance: red = danger, amber = caution, green = safe. */
    override fun show(text: String) {
        runOnUiThread {
            resultView.text = text
            val colour = when {
                text.startsWith("STOP") || text.startsWith("KEEP") -> R.color.danger
                text.startsWith("PERSON") || text.startsWith("Obstacle") || text.startsWith("Hold") || text.startsWith("Too dark") -> R.color.warning
                text.startsWith("Path looks clear") || text.startsWith("\u20B9") -> R.color.success
                else -> R.color.heading
            }
            resultView.setTextColor(getColor(colour))
        }
    }

    override fun buzz(ms: Long) {
        try { vibrator?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)) } catch (e: Exception) { }
    }

    override fun isUpright(): Boolean = upright

    private fun resumeVoiceSoon() {
        handler.postDelayed({ if (visible && !speaker.isSpeaking) voice.start() }, 400)
    }

    private fun setPaused(value: Boolean) {
        paused = value
        pauseButton.text = if (paused) "\u25B6  Resume" else "\u23F8  Pause"
        statusView.text = if (paused) "Paused" else "$mode is on"
    }

    /** Hands-free commands while the camera is running. */
    private fun handleVoice(raw: String) {
        val c = raw.lowercase()
        fun has(vararg words: String) = words.any { it in c }
        when {
            has("stop", "go back", "home", "exit", "close", "back") -> {
                speaker.say("Closing.", Speaker.Kind.REPLY)
                handler.postDelayed({ finish() }, 900)
            }
            has("pause", "wait", "hold on") -> { setPaused(true); speaker.say("Paused.", Speaker.Kind.REPLY) }
            has("resume", "continue", "start") -> { setPaused(false); speaker.say("Resumed.", Speaker.Kind.REPLY) }
            has("repeat", "say again") ->
                speaker.say(if (speaker.lastMessage.isEmpty()) "Nothing to repeat yet." else speaker.lastMessage, Speaker.Kind.REPLY)
            has("talk less", "be quiet", "quiet mode") -> {
                speaker.minimal = true
                speaker.say("Okay. Only important warnings.", Speaker.Kind.REPLY)
            }
            has("talk more", "normal mode") -> {
                speaker.minimal = false
                speaker.say("Okay.", Speaker.Kind.REPLY)
            }
            has("help") -> speaker.say("You can say pause, resume, repeat, talk less, or stop.", Speaker.Kind.REPLY)
        }
    }

    private fun startCamera() {
        statusView.text = "$mode is on"
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            cameraProvider = providerFuture.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(cameraExecutor) { proxy -> handleFrame(proxy) }
            try {
                cameraProvider?.unbindAll()
                cameraProvider?.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                val intro = when {
                    mode.contains("Currency", ignoreCase = true) -> "Hold the note flat in front of the camera."
                    mode.contains("Read", ignoreCase = true) -> "Hold the page steady in front of the camera."
                    mode.contains("Find", ignoreCase = true) -> "Move the camera slowly. I will name what I see."
                    else -> "Walking guide on. Hold the phone upright at chest height."
                }
                speaker.say(intro, Speaker.Kind.REPLY)
            } catch (e: Exception) {
                statusView.text = "Could not start camera: ${e.localizedMessage ?: "unknown error"}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun handleFrame(proxy: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if (paused || now - lastRun < processor.intervalMs) {
            proxy.close()
            return
        }
        lastRun = now
        try {
            val bitmap = proxy.use { FrameUtils.uprightBitmap(it, Config.FRAME_MAX_SIDE) }
            processor.process(bitmap)
        } catch (e: Exception) {
            runOnUiThread { statusView.text = "Analysis error: ${e.localizedMessage ?: "unknown"}" }
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        voice.stop()
        cameraProvider?.unbindAll()
        cameraExecutor.shutdown()
        processor.close()
        speaker.shutdown()
        super.onDestroy()
    }
}
