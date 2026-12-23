package com.example.visionguideai

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * One place that decides what is spoken. Keeps the assistant short and calm:
 * REPLY = answer to the user (always spoken), ALERT = danger (spoken, repeats rarely),
 * INFO = nice-to-know (skipped in quiet mode, rate limited).
 */
class Speaker(context: Context, private val onSpeaking: (Boolean) -> Unit) : TextToSpeech.OnInitListener {
    enum class Kind { REPLY, ALERT, INFO }

    private val handler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("visionguide", Context.MODE_PRIVATE)
    private var tts: TextToSpeech? = TextToSpeech(context, this)
    private var ready = false
    private val pending = ArrayList<Pair<String, String>>()
    private val lastSaid = HashMap<String, Long>()
    private var lastSpokenAt = 0L
    private var counter = 0

    var lastMessage: String = ""
        private set

    var minimal: Boolean
        get() = prefs.getBoolean("minimal_talk", false)
        set(value) { prefs.edit().putBoolean("minimal_talk", value).apply() }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val engine = tts ?: return
        val result = engine.setLanguage(Locale("en", "IN"))
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale.US)
        }
        engine.setSpeechRate(prefs.getFloat("speech_rate", 1.05f))
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { handler.post { onSpeaking(true) } }
            override fun onDone(utteranceId: String?) { handler.post { onSpeaking(false) } }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { handler.post { onSpeaking(false) } }
        })
        ready = true
        pending.forEach { speakNow(it.first) }
        pending.clear()
    }

    /** Safe to call from any thread. */
    fun say(text: String, kind: Kind = Kind.INFO, key: String = text) {
        handler.post { sayOnMain(text, kind, key) }
    }

    private fun sayOnMain(text: String, kind: Kind, key: String) {
        val now = SystemClock.elapsedRealtime()
        when (kind) {
            Kind.REPLY -> {}
            Kind.ALERT -> if (now - (lastSaid[key] ?: 0L) < Config.ALERT_SAME_GAP_MS) return
            Kind.INFO -> {
                if (minimal) return
                if (now - lastSpokenAt < Config.MIN_GAP_MS) return
                if (now - (lastSaid[key] ?: 0L) < Config.INFO_SAME_GAP_MS) return
                if (tts?.isSpeaking == true) return
            }
        }
        lastSaid[key] = now
        if (!ready) {
            if (pending.size < 3) pending.add(Pair(text, key))
            return
        }
        speakNow(text)
    }

    private fun speakNow(text: String) {
        lastSpokenAt = SystemClock.elapsedRealtime()
        lastMessage = text
        counter++
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "vg_$counter")
    }

    fun applyRate() { tts?.setSpeechRate(prefs.getFloat("speech_rate", 1.05f)) }

    val isSpeaking: Boolean get() = tts?.isSpeaking == true

    fun stop() { tts?.stop() }

    fun shutdown() {
        handler.removeCallbacksAndMessages(null)
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
