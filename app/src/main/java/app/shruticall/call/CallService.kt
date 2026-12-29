package app.shruticall.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.shruticall.MainActivity
import app.shruticall.R
import app.shruticall.data.signed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/** Keeps the class going when the app is not on screen, with a notification to control it from. */
class CallService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching = false

    /** Sound keeps the phone awake, but there is none while a lost call tries to come back. */
    private val awake by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:call")
            .apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android wants the notification up right away, whatever the reason for starting.
        show(CallManager.state.value)
        when (intent?.action) {
            ACTION_LEAVE -> CallManager.leave()
            ACTION_SWITCH -> CallManager.toggleTransposed(this)
        }
        if (!watching) {
            watching = true
            scope.launch {
                CallManager.state
                    .distinctUntilChangedBy { listOf(it.phase, it.transposed, it.shift, it.otherName) }
                    .collect { state ->
                        if (state.phase == CallManager.Phase.RECONNECTING) awake.acquire(CallManager.COME_BACK_LIMIT_MS + 60_000) else awake.release()
                        if (state.phase == CallManager.Phase.IDLE) stop() else show(state)
                    }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        awake.release()
        super.onDestroy()
    }

    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun show(state: CallManager.State) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(state), type)
    }

    private fun notification(state: CallManager.State): Notification {
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.channel_call), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setColor(getColor(R.color.brand))
            .setContentTitle(state.otherName?.let { "Class with $it" } ?: "Music class")
            .setContentText(
                when (state.phase) {
                    CallManager.Phase.WAITING -> "Waiting for the other person"
                    CallManager.Phase.CONNECTING, CallManager.Phase.RECONNECTING -> "Connecting"
                    else -> if (state.transposed) "Transposed (${signed(state.shift)})" else "You're listening to the original"
                },
            )
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .addAction(0, if (state.transposed) "Hear the original" else "Hear it transposed", action(ACTION_SWITCH))
            .addAction(0, "Leave", action(ACTION_LEAVE))
            .build()
    }

    private fun action(name: String): PendingIntent = PendingIntent.getService(
        this,
        name.hashCode(),
        Intent(this, CallService::class.java).setAction(name),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private companion object {
        const val CHANNEL_ID = "call"
        const val NOTIFICATION_ID = 1
        const val ACTION_LEAVE = "app.shruticall.LEAVE"
        const val ACTION_SWITCH = "app.shruticall.SWITCH"
    }
}
