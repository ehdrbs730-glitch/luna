package com.luna.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class ActionReceiver : BroadcastReceiver() {
    companion object {
        const val SAVE = "com.luna.app.SAVE"
        const val IGNORE = "com.luna.app.IGNORE"
        const val DELETE = "com.luna.app.DELETE"
        const val STOP = "com.luna.app.STOP"

        fun save(ctx: Context, e: Store.Ev): Boolean {
            if (e.status == "saved" && e.calId > 0) return true
            if (e.action == "change") {
                // 시간이 바뀐 약속이면 루나가 전에 저장한 같은 상대의 일정을 지우고 새로 넣는다
                val now = System.currentTimeMillis()
                val old = Store.events(ctx).firstOrNull {
                    it.id != e.id && it.status == "saved" && it.calId > 0 && e.who.isNotBlank() && it.who == e.who && it.start > now - 86_400_000L
                }
                if (old != null) { Cal.deleteId(ctx, old.calId); old.status = "deleted"; Store.putEv(ctx, old) }
            }
            val id = Cal.insert(ctx, e)
            if (id != null) {
                e.calId = id
                e.status = "saved"
                Store.putEv(ctx, e)
                Alarms.scheduleReminder(ctx, e)
                Notifier.info(ctx, e.id, "✅ 저장했어요", e.title + " · " + Fmt.when_(e.start, e.allDay))
                LunaWidget.refresh(ctx)
                return true
            }
            Notifier.info(ctx, e.id, "저장하지 못했어요", "루나 앱에서 캘린더 권한을 허용해 주세요")
            return false
        }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == STOP) {
            WakeService.quietUntil = 0L
            try { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).cancel(intent.getIntExtra("nid", 0)) } catch (x: Exception) { }
            return
        }
        val id = intent.getStringExtra("id") ?: return
        val e = Store.getEv(ctx, id) ?: return
        when (intent.action) {
            SAVE -> save(ctx, e)
            DELETE -> {
                val n = Cal.deleteLuna(ctx, e)
                e.status = "deleted"
                Store.putEv(ctx, e)
                Notifier.info(ctx, e.id, if (n > 0) "🗑️ 캘린더에서 삭제했어요" else "루나가 저장한 일정 중에는 없어요. 캘린더에서 직접 확인해 주세요", e.title)
                LunaWidget.refresh(ctx)
            }
            IGNORE -> {
                e.status = "ignored"
                Store.putEv(ctx, e)
                Notifier.cancel(ctx, e.id)
            }
        }
    }
}
