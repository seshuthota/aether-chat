package dev.aether.chatapp.core.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps a reply going when the user leaves the app or the screen turns off.
 *
 * Without it Android's cached-app freezer stops the process a few seconds
 * after it leaves the foreground (the engine thread sits in
 * do_freezer_trap), and with the screen off the CPU may suspend. While the
 * engine is [EngineState.Generating] this service holds the process in the
 * foreground-service state, with a quiet notification and a Stop action,
 * and a partial wake lock; it stops itself when the reply ends.
 *
 * Android 12+ defers a foreground service's notification for about 10 s, so
 * a short reply finishes before anything shows.
 */
class ReplyService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var watching = false

    private val engine: EngineHost get() = (application as AetherChatApp).container.engine

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            engine.stop()
            if (!watching) stopSelf(startId)
            return START_NOT_STICKY
        }
        // startForeground must follow startForegroundService within a few
        // seconds, even when the reply has already ended.
        val modelName = (engine.state.value as? EngineState.Generating)?.info?.modelName
        // The specialUse type exists from Android 14; before it a service
        // starts without one.
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(this, modelName), type)
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AetherChat:reply")
                .apply { acquire(MAX_REPLY_MS) }
        }
        if (!watching) {
            watching = true
            scope.launch {
                engine.state.first { it !is EngineState.Generating }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "replies"
        const val NOTIFICATION_ID = 2
        const val ACTION_STOP = "dev.aether.chatapp.STOP_REPLY"

        /** The wake lock's safety limit: no reply runs this long. */
        private const val MAX_REPLY_MS = 60 * 60_000L

        /**
         * Starts the service whenever the engine begins a reply. Called once,
         * from the Application; replies start from the chat screen, so the
         * app is in the foreground when the service starts.
         */
        fun watch(context: Context, engine: EngineHost, scope: CoroutineScope) {
            val app = context.applicationContext
            scope.launch {
                var generating = false
                engine.state.collect { state ->
                    val now = state is EngineState.Generating
                    if (now && !generating) start(app)
                    generating = now
                }
            }
        }

        private fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, ReplyService::class.java))
            } catch (e: IllegalStateException) {
                // ForegroundServiceStartNotAllowedException: a reply started
                // while the app was already in the background (a test, or a
                // turn queued as the user left). It still runs, unprotected.
                Log.w("ReplyService", "could not start the foreground service", e)
            }
        }

        private fun notification(context: Context, modelName: String?): Notification {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Replies in progress", NotificationManager.IMPORTANCE_LOW),
            )
            val open = PendingIntent.getActivity(
                context,
                0,
                // As the launcher does: brings the existing task forward
                // instead of stacking a second chat screen.
                Intent(context, MainActivity::class.java)
                    .setAction(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val stop = PendingIntent.getService(
                context,
                1,
                Intent(context, ReplyService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_edit)
                .setContentTitle("Writing a reply…")
                .setContentText(modelName ?: "Aether Chat")
                .setContentIntent(open)
                .addAction(0, "Stop", stop)
                .setOngoing(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setProgress(0, 0, true)
                .build()
        }
    }
}
