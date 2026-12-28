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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.shruticall.MainActivity
import app.shruticall.R
import app.shruticall.data.Role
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android wants the notification up right away, whatever the reason for starting.
        show(CallManager.state.value)
        when (intent?.action) {
            ACTION_LEAVE -> CallManager.leave()
            ACTION_TOGGLE_SHIFT -> CallManager.toggleShift(this)
        }
        if (!watching) {
            watching = true
            scope.launch {
                CallManager.state
                    .distinctUntilChangedBy { listOf(it.phase, it.shiftOn, it.gap, it.otherName) }
                    .collect { state -> if (state.phase == CallManager.Phase.IDLE) stop() else show(state) }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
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
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setColor(getColor(R.color.brand))
            .setContentTitle(state.otherName?.let { "Class with $it" } ?: "Music class")
            .setContentText(
                when (state.phase) {
                    CallManager.Phase.WAITING -> "Waiting for the other person"
                    CallManager.Phase.CONNECTING, CallManager.Phase.RECONNECTING -> "Connecting"
                    else -> if (state.role == Role.STUDENT && state.shiftOn) "Shift is on (${signed(state.gap)})" else "Class is on"
                },
            )
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
        if (state.role == Role.STUDENT) {
            builder.addAction(0, if (state.shiftOn) "Turn shift off" else "Turn shift on", action(ACTION_TOGGLE_SHIFT))
        }
        return builder.addAction(0, "Leave", action(ACTION_LEAVE)).build()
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
        const val ACTION_TOGGLE_SHIFT = "app.shruticall.TOGGLE_SHIFT"
    }
}
