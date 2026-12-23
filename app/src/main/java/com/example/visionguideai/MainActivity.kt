package com.example.visionguideai

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var statusText: TextView
    private lateinit var helpText: TextView
    private lateinit var voiceButton: Button
    private lateinit var listener: ContinuousListener
    private lateinit var speaker: Speaker
    private lateinit var assistant: Assistant
    private val handler = Handler(Looper.getMainLooper())
    private var tone: ToneGenerator? = null
    private var visible = false
    private var sessionStarted = false
    private var greeted = false
    private var voiceEnabled = true
    private var sleepAfterSpeech = false
    private var lastUnknownSpoken = 0L
    private val prefsStore by lazy { getSharedPreferences("visionguide", MODE_PRIVATE) }
    private val navRegex = Regex("(navigate to|take me to|directions to)\\s+(.+)")
    private val callPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val contactPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    private val openRegex = Regex("^(?:please\\s+)?(?:open|launch)\\s+(?:the\\s+)?(.+?)(?:\\s+app)?$")
    private val callRegex = Regex("^(?:please\\s+)?(?:call|phone|dial|ring)\\s+(?:my\\s+)?(.+)$")

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (micGranted()) startVoiceSession() else {
            statusText.text = "Microphone permission is needed for the voice assistant."
            speaker.say("I need microphone permission. Please ask a sighted helper to allow it in settings.", Speaker.Kind.REPLY)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        helpText = findViewById(R.id.helpText)
        voiceButton = findViewById(R.id.voiceButton)
        assistant = Assistant(this)
        listener = ContinuousListener(this) { text, isFinal -> if (isFinal) handleCommand(text) }
        // Stop listening while speaking so the assistant never hears itself.
        speaker = Speaker(this) { speaking -> if (speaking) listener.stop() else afterSpeech() }

        // Optional for sighted users: pause / resume the always-on voice assistant.
        voiceButton.setOnClickListener {
            if (voiceEnabled) {
                voiceEnabled = false
                listener.stop()
                voiceButton.text = "\uD83C\uDF99  Resume voice assistant"
                statusText.text = "Voice assistant paused"
            } else {
                voiceEnabled = true
                voiceButton.text = "\uD83C\uDF99  Voice assistant is on"
                listener.start()
                statusText.text = "Listening..."
            }
        }

        findViewById<Button>(R.id.objectButton).setOnClickListener { openDetection("Find objects") }
        findViewById<Button>(R.id.textButton).setOnClickListener { openDetection("Read text") }
        findViewById<Button>(R.id.obstacleButton).setOnClickListener { openDetection("Walking guide") }
        findViewById<Button>(R.id.navigationButton).setOnClickListener {
            speaker.say("Say navigate to, then the place name.", Speaker.Kind.REPLY)
        }
        findViewById<Button>(R.id.currencyButton).setOnClickListener { openDetection("Currency") }
        findViewById<Button>(R.id.personButton).setOnClickListener { openDetection("Walking guide") }
        findViewById<Button>(R.id.startGuideButton).setOnClickListener { openDetection("Walking guide") }
        findViewById<Button>(R.id.settingsButton).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<Button>(R.id.emergencyButton).apply {
            setOnClickListener { callEmergencyContact() }
            // Sighted helper: long press to save the emergency phone number.
            setOnLongClickListener { promptEmergencyNumber(); true }
        }
    }

    override fun onStart() {
        super.onStart()
        visible = true
        speaker.applyRate()
        WakeWordService.screenStarted()
        NotificationManagerCompat.from(this).cancel(WakeWordService.WAKE_NOTIFICATION_ID)
        ensurePermissions()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onStop() {
        visible = false
        sessionStarted = false
        listener.stop()
        WakeWordService.screenStopped()
        super.onStop()
    }

    private fun micGranted() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun ensurePermissions() {
        val needed = mutableListOf<String>()
        if (!micGranted()) needed += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) needed += Manifest.permission.POST_NOTIFICATIONS
        if (needed.isEmpty()) startVoiceSession() else permissionLauncher.launch(needed.toTypedArray())
    }

    private fun startVoiceSession() {
        if (!visible || !micGranted() || sessionStarted) return
        sessionStarted = true

        // Wake-word service keeps running after the app is closed or put to sleep.
        if (prefsStore.getBoolean("wake_enabled", true)) {
            try { WakeWordService.start(this) } catch (e: Exception) { }
        }

        if (!Settings.canDrawOverlays(this) && !prefsStore.getBoolean("overlay_prompted", false)) {
            prefsStore.edit().putBoolean("overlay_prompted", true).apply()
            speaker.say("One time setup. Please ask a sighted helper to allow Display over other apps for VisionGuide AI, so I can open when you call me.", Speaker.Kind.REPLY)
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } catch (e: Exception) { }
            return
        }

        val fromWake = intent?.getBooleanExtra("from_wake", false) == true
        intent?.removeExtra("from_wake")
        val name = assistant.userName
        val greeting = when {
            fromWake -> "Yes? I'm listening."
            !greeted && name != null -> assistant.greetingForNow() + ", " + name + ". Good to hear you."
            !greeted -> assistant.greetingForNow() + "! I'm Vision, your assistant. Say help any time."
            else -> "I'm listening."
        }
        greeted = true
        statusText.text = greeting
        helpText.text = "Say: walking guide, read text, rupee note, open an app, call a friend, navigate, emergency, or just chat."
        voiceButton.text = "\uD83C\uDF99  Voice assistant is on"
        speaker.say(greeting, Speaker.Kind.REPLY)
    }

    private fun beep() {
        try {
            if (tone == null) tone = ToneGenerator(AudioManager.STREAM_MUSIC, 60)
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 80)
        } catch (e: Exception) { }
    }

    private fun afterSpeech() {
        if (sleepAfterSpeech) {
            sleepAfterSpeech = false
            moveTaskToBack(true)
            return
        }
        if (visible && voiceEnabled && sessionStarted) {
            handler.postDelayed({
                if (visible && voiceEnabled && sessionStarted && !speaker.isSpeaking) {
                    beep() // "your turn" sound, so the assistant needs fewer words
                    handler.postDelayed({
                        if (visible && voiceEnabled && sessionStarted && !speaker.isSpeaking) {
                            listener.start()
                            statusText.text = "Listening..."
                        }
                    }, 250)
                }
            }, 250)
        }
    }

    private fun handleCommand(rawCommand: String) {
        val c = rawCommand.lowercase(Locale.getDefault())
        fun has(vararg words: String) = words.any { it in c }
        statusText.text = "You said: $rawCommand"
        when {
            "vision" in c && "guide" in c -> speaker.say("I'm here. How can I help?", Speaker.Kind.REPLY)
            has("talk less", "be quiet", "less talking", "quiet mode", "shut up") -> {
                speaker.minimal = true
                speaker.say("Okay. I will only warn you about important things.", Speaker.Kind.REPLY)
            }
            has("talk more", "normal mode", "talk normally") -> {
                speaker.minimal = false
                speaker.say("Okay, back to normal.", Speaker.Kind.REPLY)
            }
            has("repeat", "say that again", "say again", "pardon") ->
                speaker.say(if (speaker.lastMessage.isEmpty()) "I have nothing to repeat yet." else speaker.lastMessage, Speaker.Kind.REPLY)
            has("goodbye", "go to sleep", "stop listening", "close app", "bye") -> {
                sleepAfterSpeech = true
                speaker.say("Okay, going to sleep. Say Hey Vision Guide to wake me.", Speaker.Kind.REPLY)
            }
            has("disable wake", "turn off wake") -> {
                prefsStore.edit().putBoolean("wake_enabled", false).apply()
                WakeWordService.stop(this)
                speaker.say("Wake word turned off. Open the app to turn it on again.", Speaker.Kind.REPLY)
            }
            has("emergency", "call my contact", "call for help") -> callEmergencyContact()
            navRegex.containsMatchIn(c) -> startNavigation(navRegex.find(c)!!.groupValues[2].trim())
            openRegex.containsMatchIn(c) && openAppOrSettings(openRegex.find(c)!!.groupValues[1].trim()) -> {}
            has("who called", "missed call", "recent calls", "call history", "call log") -> readCalls(has("missed"))
            callRegex.containsMatchIn(c) && !c.startsWith("call me") -> callByName(callRegex.find(c)!!.groupValues[1].trim())
            has("rupee", "currency", "money", "note", "cash") -> openDetection("Currency")
            has("read", "text") -> openDetection("Read text")
            has("walk", "guide me", "obstacle", "wall", "path", "person", "people", "ahead", "in front of me") -> openDetection("Walking guide")
            has("what is this", "what's this", "identify", "object", "what do you see", "find") -> openDetection("Find objects")
            has("navigat", "direction") ->
                speaker.say("Say navigate to, then the place. For example, navigate to the pharmacy.", Speaker.Kind.REPLY)
            has("help", "what can i say") ->
                speaker.say("Try: walking guide, read text, rupee note, open Instagram, call a friend, navigate to a place, or emergency. You can also just talk to me.", Speaker.Kind.REPLY)
            else -> {
                val chat = assistant.reply(rawCommand)
                if (chat != null) {
                    speaker.say(chat, Speaker.Kind.REPLY)
                } else if (openRegex.containsMatchIn(c)) {
                    speaker.say("I couldn't find an app called " + openRegex.find(c)!!.groupValues[1].trim() + ".", Speaker.Kind.REPLY)
                } else {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUnknownSpoken > 10_000) {
                        lastUnknownSpoken = now
                        speaker.say("Sorry, I didn't get that. Say help to hear what I can do.", Speaker.Kind.REPLY)
                    }
                }
            }
        }
    }

    private fun openAppOrSettings(target: String): Boolean {
        if (target in setOf("settings", "setting", "assistant settings", "app settings", "vision guide settings")) {
            speaker.say("Opening settings.", Speaker.Kind.REPLY)
            startActivity(Intent(this, SettingsActivity::class.java))
            return true
        }
        val app = PhoneHelper.findApp(this, target) ?: return false
        val launch = packageManager.getLaunchIntentForPackage(app.second) ?: return false
        speaker.say("Opening " + app.first + ".", Speaker.Kind.REPLY)
        handler.postDelayed({ try { startActivity(launch) } catch (e: Exception) { } }, 1200)
        return true
    }

    private fun placeCall(number: String) {
        handler.postDelayed({
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
            val action = if (granted) Intent.ACTION_CALL else Intent.ACTION_DIAL
            try { startActivity(Intent(action, Uri.parse("tel:" + Uri.encode(number)))) } catch (e: Exception) {
                speaker.say("I could not place the call.", Speaker.Kind.REPLY)
            }
        }, 1500)
    }

    private fun callByName(spoken: String) {
        val digits = spoken.filter { it.isDigit() }
        if (digits.length >= 6) {
            speaker.say("Calling that number.", Speaker.Kind.REPLY)
            placeCall(digits)
            return
        }
        if (!PhoneHelper.has(this, Manifest.permission.READ_CONTACTS)) {
            speaker.say("I need permission to read your contacts. Please allow it, then ask me again.", Speaker.Kind.REPLY)
            contactPerms.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.READ_CALL_LOG))
            return
        }
        val matches = PhoneHelper.findContacts(this, spoken)
        when {
            matches.isEmpty() -> speaker.say("I couldn't find $spoken in your contacts.", Speaker.Kind.REPLY)
            matches.size == 1 -> {
                speaker.say("Calling " + matches[0].name + ".", Speaker.Kind.REPLY)
                placeCall(matches[0].number)
            }
            else -> speaker.say(
                "I found " + matches.size + " contacts: " + matches.take(3).joinToString(", ") { it.name } + ". Please say the full name.",
                Speaker.Kind.REPLY
            )
        }
    }

    private fun readCalls(missedOnly: Boolean) {
        if (!PhoneHelper.has(this, Manifest.permission.READ_CALL_LOG)) {
            speaker.say("I need permission to read your call history. Please allow it, then ask me again.", Speaker.Kind.REPLY)
            contactPerms.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.READ_CALL_LOG))
            return
        }
        val calls = PhoneHelper.recentCalls(this, missedOnly)
        if (calls.isEmpty()) {
            speaker.say(if (missedOnly) "You have no missed calls." else "I can't find any recent calls.", Speaker.Kind.REPLY)
        } else {
            speaker.say(calls.joinToString(". ") + ".", Speaker.Kind.REPLY)
        }
    }

    private fun openDetection(mode: String) {
        startActivity(Intent(this, DetectionActivity::class.java).putExtra("mode", mode))
    }

    private fun startNavigation(place: String) {
        speaker.say("Walking directions to $place.", Speaker.Kind.REPLY)
        handler.postDelayed({
            try {
                startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${Uri.encode(place)}&mode=w"))
                        .setPackage("com.google.android.apps.maps")
                )
            } catch (e: Exception) {
                speaker.say("Google Maps is not available on this phone.", Speaker.Kind.REPLY)
            }
        }, 2000)
    }

    private fun callEmergencyContact() {
        val number = prefsStore.getString("emergency_number", null)
        if (number.isNullOrBlank()) {
            statusText.text = "No emergency contact saved. Long press this button to add one."
            speaker.say("No emergency contact is saved. Please ask a sighted helper to long press the emergency button and enter a number.", Speaker.Kind.REPLY)
            return
        }
        speaker.say("Calling your emergency contact.", Speaker.Kind.REPLY)
        handler.postDelayed({
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
            val action = if (granted) Intent.ACTION_CALL else Intent.ACTION_DIAL
            try { startActivity(Intent(action, Uri.parse("tel:" + Uri.encode(number)))) } catch (e: Exception) {
                speaker.say("I could not place the call.", Speaker.Kind.REPLY)
            }
        }, 1500)
    }

    private fun promptEmergencyNumber() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_PHONE
            hint = "Emergency phone number"
            setText(prefsStore.getString("emergency_number", ""))
        }
        AlertDialog.Builder(this)
            .setTitle("Emergency contact")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                prefsStore.edit().putString("emergency_number", input.text.toString().trim()).apply()
                callPermission.launch(Manifest.permission.CALL_PHONE)
                speaker.say("Emergency contact saved.", Speaker.Kind.REPLY)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        listener.stop()
        speaker.shutdown()
        tone?.release()
        super.onDestroy()
    }
}
