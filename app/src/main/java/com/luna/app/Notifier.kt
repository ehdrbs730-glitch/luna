package com.luna.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.app.Notification
import android.media.AudioAttributes
import android.media.RingtoneManager

object Notifier {
    const val CH_SCHEDULE = "schedule2"
    const val CH_INFO = "info"
    const val CH_POPUP = "popup"
    const val CH_BRIEF = "brief"
    const val CH_URGENT = "urgent"
    const val CH_ALARM = "alarm2"

    private fun nm(ctx: Context) = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun ensure(ctx: Context) {
        val m = nm(ctx)
        try { m.deleteNotificationChannel("schedule") } catch (e: Exception) { }
        m.createNotificationChannel(NotificationChannel(CH_SCHEDULE, "일정 감지 (바로 팝업)", NotificationManager.IMPORTANCE_HIGH))
        m.createNotificationChannel(NotificationChannel(CH_INFO, "루나 알림", NotificationManager.IMPORTANCE_LOW))
        m.createNotificationChannel(NotificationChannel(CH_POPUP, "중요한 방 · 내 이름 · 경고", NotificationManager.IMPORTANCE_HIGH))
        m.createNotificationChannel(NotificationChannel(CH_BRIEF, "브리핑 · 약속 전 알림", NotificationManager.IMPORTANCE_DEFAULT))
        val urgent = NotificationChannel(CH_URGENT, "긴급 연락 (무음이어도 소리)", NotificationManager.IMPORTANCE_HIGH)
        val aa = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        urgent.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), aa)
        urgent.enableVibration(true)
        urgent.vibrationPattern = longArrayOf(0, 700, 300, 700, 300, 700)
        m.createNotificationChannel(urgent)
        try { m.deleteNotificationChannel("alarm") } catch (e: Exception) { }
        val alarm = NotificationChannel(CH_ALARM, "알람 · 타이머 (무음이어도 소리)", NotificationManager.IMPORTANCE_HIGH)
        val tone = try { RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_ALARM) } catch (e: Exception) { null }
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        alarm.setSound(tone, aa)
        alarm.enableVibration(true)
        alarm.vibrationPattern = longArrayOf(0, 800, 400, 800, 400, 800)
        alarm.setBypassDnd(true)
        alarm.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        m.createNotificationChannel(alarm)
    }

    private fun idOf(evId: String): Int = (evId.hashCode() and 0x7fffffff)

    private fun action(ctx: Context, act: String, evId: String, req: Int): PendingIntent {
        val i = Intent(ctx, ActionReceiver::class.java)
        i.action = act
        i.putExtra("id", evId)
        return PendingIntent.getBroadcast(ctx, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun askSave(ctx: Context, e: Store.Ev, overlap: List<Cal.Item>) {
        ensure(ctx)
        val nid = idOf(e.id)
        val sb = StringBuilder()
        sb.append("🕖 ").append(Fmt.when_(e.start, e.allDay))
        if (!e.allDay) sb.append(" ~ ").append(Fmt.time(e.end))
        if (e.location.isNotBlank()) sb.append("\n📍 ").append(e.location)
        if (e.who.isNotBlank()) sb.append("\n👤 ").append(e.who)
        if (e.prep.isNotBlank()) sb.append("\n🎒 ").append(e.prep)
        if (overlap.isNotEmpty()) sb.append("\n⚠️ 겹치는 일정: ").append(overlap.joinToString(", ") { it.title + " " + Fmt.time(it.begin) })
        sb.append("\n💬 ").append(e.source.take(80))
        val cancel = e.action == "cancel"
        val title = if (cancel) "🗑️ 일정이 취소된 것 같아요: ${e.title}" else "📅 ${e.title} — 저장할까요?"
        val b = Notification.Builder(ctx, CH_SCHEDULE)
            .setSmallIcon(R.drawable.ic_moon_mono)
            .setContentTitle(title)
            .setContentText(Fmt.when_(e.start, e.allDay) + (if (e.location.isNotBlank()) " · " + e.location else ""))
            .setStyle(Notification.BigTextStyle().bigText(sb.toString()))
            .setAutoCancel(false)
        if (cancel) {
            b.addAction(Notification.Action.Builder(null, "캘린더에서 삭제", action(ctx, ActionReceiver.DELETE, e.id, nid)).build())
        } else {
            b.addAction(Notification.Action.Builder(null, "저장", action(ctx, ActionReceiver.SAVE, e.id, nid)).build())
        }
        b.addAction(Notification.Action.Builder(null, "무시", action(ctx, ActionReceiver.IGNORE, e.id, nid + 1)).build())
        try { nm(ctx).notify(nid, b.build()) } catch (ex: Exception) { }
    }

    fun info(ctx: Context, evId: String, title: String, text: String) {
        ensure(ctx)
        val b = Notification.Builder(ctx, CH_INFO)
            .setSmallIcon(R.drawable.ic_moon_mono)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setTimeoutAfter(15000)
        try { nm(ctx).notify(idOf(evId), b.build()) } catch (ex: Exception) { }
    }

    fun cancel(ctx: Context, evId: String) {
        nm(ctx).cancel(idOf(evId))
    }

    private fun openLuna(ctx: Context, say: String, req: Int): PendingIntent {
        val i = Intent(ctx, ListenActivity::class.java)
        i.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        i.putExtra("say", say)
        return PendingIntent.getActivity(ctx, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** 알람 · 타이머: 끌 때까지 알람 소리가 계속 울린다. */
    fun ring(ctx: Context, id: Long, text: String) {
        ensure(ctx)
        val nid = ("ring$id".hashCode() and 0x7fffffff)
        val stop = Intent(ctx, ActionReceiver::class.java)
        stop.action = ActionReceiver.STOP
        stop.putExtra("nid", nid)
        val sp = PendingIntent.getBroadcast(ctx, nid, stop, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val timer = text.contains("타이머")
        val b = Notification.Builder(ctx, CH_ALARM)
            .setSmallIcon(R.drawable.ic_moon_mono)
            .setContentTitle(if (timer) "⏰ 타이머가 끝났어요" else "⏰ 알람이에요")
            .setContentText(Fmt.clock(System.currentTimeMillis()) + " · " + text + " · 눌러서 끄기")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(sp)
            .setDeleteIntent(sp)
            .setAutoCancel(true)
            .setTimeoutAfter(10 * 60_000L)
            .addAction(Notification.Action.Builder(null, "끄기", sp).build())
        try {
            val n = b.build()
            n.flags = n.flags or Notification.FLAG_INSISTENT      // 끌 때까지 소리를 되풀이한다
            nm(ctx).notify(nid, n)
            Store.log(ctx, "⏰ 울림 · $text")
        } catch (ex: Exception) { }
    }

    /** 울리고 있는 알람 · 타이머를 모두 끈다. 끈 개수를 돌려준다. */
    fun stopRinging(ctx: Context): Int {
        var n = 0
        try {
            for (s in nm(ctx).activeNotifications) if (s.notification.channelId == CH_ALARM) { nm(ctx).cancel(s.id); n++ }
            WakeService.quietUntil = 0L
        } catch (e: Exception) { }
        return n
    }

    /** 채널을 골라 일반 알림을 띄운다. read가 있으면 '읽어줘' 버튼을 붙인다. */
    fun post(ctx: Context, channel: String, key: String, title: String, text: String, read: String? = null, nav: String? = null) {
        ensure(ctx)
        val nid = (key.hashCode() and 0x7fffffff)
        val b = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_moon_mono)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
        if (read != null) {
            val pi = openLuna(ctx, read, nid)
            b.setContentIntent(pi)
            b.addAction(Notification.Action.Builder(null, "읽어줘", pi).build())
        }
        if (!nav.isNullOrBlank()) {
            try {
                val gi = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=" + android.net.Uri.encode(nav)))
                gi.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                val gp = PendingIntent.getActivity(ctx, nid + 7, gi, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                b.addAction(Notification.Action.Builder(null, "길찾기", gp).build())
            } catch (ex: Exception) { }
        }
        try { nm(ctx).notify(nid, b.build()) } catch (ex: Exception) { }
    }
}
