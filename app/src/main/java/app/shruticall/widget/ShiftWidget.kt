package app.shruticall.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.shruticall.R
import app.shruticall.call.CallManager
import app.shruticall.data.Role
import app.shruticall.data.Store
import app.shruticall.data.signed

/** Home screen switch for the shift. Works during a call and remembers the choice between calls. */
class ShiftWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val view = draw(context)
        ids.forEach { manager.updateAppWidget(it, view) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE) CallManager.toggleShift(context)
    }

    companion object {
        private const val ACTION_TOGGLE = "app.shruticall.WIDGET_TOGGLE"

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, ShiftWidget::class.java))
            if (ids.isEmpty()) return
            val view = draw(context)
            ids.forEach { manager.updateAppWidget(it, view) }
        }

        private fun draw(context: Context): RemoteViews {
            val on = Store(context).shiftOn
            val call = CallManager.state.value
            val shifting = on && call.phase == CallManager.Phase.IN_CLASS && call.role == Role.STUDENT
            val tap = PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, ShiftWidget::class.java).setAction(ACTION_TOGGLE),
                PendingIntent.FLAG_IMMUTABLE,
            )
            return RemoteViews(context.packageName, R.layout.widget_shift).apply {
                setInt(R.id.widget_root, "setBackgroundResource", if (on) R.drawable.widget_on else R.drawable.widget_off)
                setTextViewText(R.id.widget_state, context.getString(if (on) R.string.widget_on else R.string.widget_off))
                setTextViewText(R.id.widget_detail, if (shifting) signed(call.gap) else context.getString(R.string.widget_label))
                val color = context.getColor(if (on) R.color.widget_on_text else R.color.widget_off_text)
                setTextColor(R.id.widget_state, color)
                setTextColor(R.id.widget_detail, color)
                setOnClickPendingIntent(R.id.widget_root, tap)
            }
        }
    }
}
