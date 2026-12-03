package dev.aether.chatapp.core.duplex

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.aether.chatapp.AetherChatApp
import dev.aether.chatapp.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Holds a talk in the foreground (6.4): a `microphone` foreground service
 * with a notification (elapsed time, Stop) and a partial wake lock, while
 * [DuplexHost.state] is [TalkState.Talking] or [TalkState.Stopping]; it
 * stops itself when the talk ends.
 *
 * Android 14+ starts a microphone service only while the app is visible and
 * RECORD_AUDIO is granted: [watch] starts it the moment a talk starts,
 * which is the Talk screen's Start. It is also what keeps the vendor
 * freezer off the process (the engine's D8 finding).
 */
class TalkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var watching = false

    private val host: DuplexHost get() = (application as AetherChatApp).container.duplexHost

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            scope.launch { host.stop(TalkEnd.STOPPED) }
            if (!watching) stopSelf(startId)
            return START_NOT_STICKY
        }
        val startedAt = (host.state.value as? TalkState.Talking)?.startedAtMs ?: System.currentTimeMillis()
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification(this, startedAt),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (e: RuntimeException) {
            // SecurityException / ForegroundServiceStartNotAllowedException: no
            // RECORD_AUDIO, or the app was not visible. The talk runs on,
            // unprotected from the freezer; say so in the log.
            Log.w(TAG, "could not start the microphone foreground service", e)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        _running.value = true
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AetherChat:talk")
                .apply { acquire(MAX_TALK_MS) }
        }
        if (!watching) {
            watching = true
            scope.launch {
                host.state.first { it !is TalkState.Talking && it !is TalkState.Stopping }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    /** The app swiped away from recents: end the talk cleanly (T5) rather than leave it running unseen. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        scope.launch { host.stop(TalkEnd.STOPPED) }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        _running.value = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "TalkService"
        const val CHANNEL = "talks"
        const val NOTIFICATION_ID = 3
        const val ACTION_STOP = "dev.aether.chatapp.STOP_TALK"

        /** The wake lock's safety limit: a talk at 8192 positions is about 5.4 minutes. */
        private const val MAX_TALK_MS = 30 * 60_000L

        private val _running = MutableStateFlow(false)

        /** Whether the service is in the foreground (for the device test and the screen). */
        val running: StateFlow<Boolean> = _running.asStateFlow()

        /** Starts the service whenever a talk starts. Called once, from the Application. */
        fun watch(context: Context, host: DuplexHost, scope: CoroutineScope) {
            val app = context.applicationContext
            scope.launch {
                var talking = false
                host.state.collect { state ->
                    val now = state is TalkState.Talking
                    if (now && !talking) start(app)
                    talking = now
                }
            }
        }

        private fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, TalkService::class.java))
            } catch (e: IllegalStateException) {
                Log.w(TAG, "could not start the talk service", e)
            }
        }

        private fun notification(context: Context, startedAt: Long): Notification {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Talks in progress", NotificationManager.IMPORTANCE_LOW),
            )
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java)
                    .setAction(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val stop = PendingIntent.getService(
                context,
                1,
                Intent(context, TalkService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Talking with LFM3 Duplex")
                .setContentText("Research model · headphones only")
                .setWhen(startedAt)
                .setUsesChronometer(true)
                .setShowWhen(true)
                .setContentIntent(open)
                .addAction(0, "Stop", stop)
                .setOngoing(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }
    }
}
