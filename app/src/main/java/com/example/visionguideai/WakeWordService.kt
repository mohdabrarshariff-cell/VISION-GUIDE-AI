package com.example.visionguideai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Background "Hey VisionGuide AI" listener. Runs as a microphone foreground service while no
 * VisionGuide screen is visible, and opens the app when the wake phrase is heard.
 */
class WakeWordService : Service() {

    companion object {
        private const val QUIET_CHANNEL = "wake_listening"
        private const val WAKE_CHANNEL = "wake_open_app"
        private const val ONGOING_ID = 1
        const val WAKE_NOTIFICATION_ID = 2

        @Volatile private var instance: WakeWordService? = null
        private var visibleScreens = 0

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, WakeWordService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WakeWordService::class.java))
        }

        /** Each VisionGuide activity calls these from onStart/onStop (main thread). */
        fun screenStarted() { visibleScreens++; instance?.updateListening() }
        fun screenStopped() { visibleScreens = maxOf(0, visibleScreens - 1); instance?.updateListening() }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var listener: ContinuousListener
    private var cooldownUntil = 0L
    private val startRunnable = Runnable { if (visibleScreens == 0) listener.start() }

    override fun onCreate() {
        super.onCreate()
        instance = this
        createChannels()
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, QUIET_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("VisionGuide AI is ready")
            .setContentText("Say “Hey VisionGuide AI” to open the assistant")
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(ONGOING_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(ONGOING_ID, notification)
            }
        } catch (e: Exception) {
            stopSelf()
            return
        }
        listener = ContinuousListener(this, joinAlternatives = true) { text, _ -> if (isWakePhrase(text)) onWakePhrase() }
        updateListening()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    private fun updateListening() {
        if (!::listener.isInitialized) return
        handler.removeCallbacks(startRunnable)
        if (visibleScreens > 0) listener.stop() else handler.postDelayed(startRunnable, 1500)
    }

    /** Speech engines often hear "vision guide" as "vision guy", "vision guard", etc. */
    private fun isWakePhrase(text: String): Boolean {
        val s = text.lowercase(Locale.ROOT).replace(Regex("[^a-z]"), "")
        return listOf("visionguide", "visionguid", "visionguy", "visionguard", "heyvision", "hayvision", "avisionguide", "visionguys", "visionkite")
            .any { it in s }
    }

    private fun onWakePhrase() {
        val now = SystemClock.elapsedRealtime()
        if (now < cooldownUntil) return
        cooldownUntil = now + 5000
        listener.stop()

        val open = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("from_wake", true)

        // Fallback for phones that block background activity launches: full-screen notification.
        val pending = PendingIntent.getActivity(
            this, 1, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val wake = NotificationCompat.Builder(this, WAKE_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Opening VisionGuide AI")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setFullScreenIntent(pending, true)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(WAKE_NOTIFICATION_ID, wake)

        // Works when "Display over other apps" has been allowed once.
        try { startActivity(open) } catch (e: Exception) { /* notification fallback above */ }

        // If the app never came to the front, go back to waiting for the wake phrase.
        handler.postDelayed({ updateListening() }, 8000)
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(QUIET_CHANNEL, "Wake word listening", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(WAKE_CHANNEL, "Open assistant", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        if (::listener.isInitialized) listener.stop()
        super.onDestroy()
    }
}
