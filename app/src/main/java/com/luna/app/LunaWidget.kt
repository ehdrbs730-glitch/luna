package com.luna.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** 홈 화면 위젯: 다음 일정을 보여 주고, 누르면 루나를 부른다. */
class LunaWidget : AppWidgetProvider() {
    companion object {
        fun refresh(ctx: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, LunaWidget::class.java))
                if (ids.isNotEmpty()) draw(ctx, mgr, ids)
            } catch (e: Exception) { }
        }

        private fun draw(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
            val now = System.currentTimeMillis()
            val next = try { Cal.between(ctx, now, now + 7 * 86_400_000L).filter { it.allDay || it.begin > now }.take(2) } catch (e: Exception) { emptyList() }
            val text = if (next.isEmpty()) "일주일 안에 일정이 없어요"
            else next.joinToString("\n") { Fmt.dayLabel(it.begin).substringBefore(" (") + " " + (if (it.allDay) "종일" else Fmt.time(it.begin)) + " · " + it.title }
            val i = Intent(ctx, ListenActivity::class.java)
            i.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            val pi = PendingIntent.getActivity(ctx, 900, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            for (id in ids) {
                val v = RemoteViews(ctx.packageName, R.layout.widget)
                v.setTextViewText(R.id.w_title, "🌙 " + Prefs(ctx).lunaName + " 부르기")
                v.setTextViewText(R.id.w_next, text)
                v.setOnClickPendingIntent(R.id.w_root, pi)
                mgr.updateAppWidget(id, v)
            }
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        try { draw(context, appWidgetManager, appWidgetIds) } catch (e: Exception) { }
    }
}
