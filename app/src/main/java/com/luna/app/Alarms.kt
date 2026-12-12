package com.luna.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.Calendar

object Alarms {
    const val MORNING = "com.luna.app.MORNING"
    const val EVENING = "com.luna.app.EVENING"
    const val REMIND = "com.luna.app.REMIND"
    const val NOTE = "com.luna.app.NOTE"
    const val CHECK = "com.luna.app.CLOCK_CHECK"
    private val CLOCK_APPS = setOf("com.sec.android.app.clockpackage", "com.google.android.deskclock")

    /** 시계 앱이 같은 분에 알람을 들고 있는지. 확실할 때만 true */
    fun clockHas(ctx: Context, at: Long): Boolean = try {
        val info = am(ctx).nextAlarmClock
        val who = info?.showIntent?.creatorPackage ?: ""
        info != null && CLOCK_APPS.contains(who) && info.triggerTime / 60_000L == at / 60_000L
    } catch (e: Exception) { false }

    private fun am(ctx: Context) = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun pi(ctx: Context, action: String, req: Int, extra: Intent.() -> Unit = {}): PendingIntent {
        val i = Intent(ctx, AlarmReceiver::class.java)
        i.action = action
        i.extra()
        return PendingIntent.getBroadcast(ctx, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** 가능하면 정확한 시각에, 안 되면 대략 그 시각에 울린다. */
    private fun set(ctx: Context, at: Long, p: PendingIntent) {
        val a = am(ctx)
        try {
            if (a.canScheduleExactAlarms()) { a.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p); return }
        } catch (e: Exception) { }
        try { a.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p); Store.log(ctx, "⚠️ 정확한 시각 예약이 안 돼서 대략적인 예약으로 걸었어요") }
        catch (e: Exception) { Store.log(ctx, "⚠️ 알림 예약 실패 · " + e.javaClass.simpleName) }
    }

    private fun nextAt(hhmm: String): Long {
        val parts = hhmm.split(":")
        val h = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 7
        val m = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 30
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, h.coerceIn(0, 23)); c.set(Calendar.MINUTE, m.coerceIn(0, 59)); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis <= System.currentTimeMillis() + 30_000L) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }

    /** 아침/저녁 브리핑 알람을 다시 맞춘다. */
    fun scheduleBriefings(ctx: Context) {
        val pr = Prefs(ctx)
        val a = am(ctx)
        val pm = pi(ctx, MORNING, 1)
        val pe = pi(ctx, EVENING, 2)
        try { a.cancel(pm); a.cancel(pe) } catch (e: Exception) { }
        if (pr.morningOn) set(ctx, nextAt(pr.morningTime), pm)
        if (pr.eveningOn) set(ctx, nextAt(pr.eveningTime), pe)
    }

    /** 휴대폰을 껐다 켜거나 앱을 새로 깔면 알람이 지워지므로 전부 다시 건다. */
    fun rescheduleAll(ctx: Context) {
        scheduleBriefings(ctx)
        try {
            val now = System.currentTimeMillis()
            for (e in Store.events(ctx)) if (e.status == "saved" && e.start > now) scheduleReminder(ctx, e)
            for (r in Notes.reminders(ctx)) {
                if (r.at > now - 60_000L) scheduleNote(ctx, r)      // 방금 울릴 차례인 것은 그대로 둔다 (울리는 쪽에서 처리한다)
                else if (r.rep > 0) Notes.fired(ctx, r.id)      // 되풀이는 다음 날로 넘겨서 다시 건다
                else {
                    // 휴대폰이 꺼져 있어서 놓친 알림은 늦게라도 알려 준다
                    if (now - r.at < 24 * 3600_000L) Notifier.post(ctx, Notifier.CH_POPUP, "note${r.id}", "⏰ 놓친 알림이 있어요", Fmt.when_(r.at, false) + " · " + r.text)
                    Notes.removeReminder(ctx, r.id)
                }
            }
        } catch (e: Exception) { }
    }

    /** 약속 1시간 전 알림 */
    fun scheduleReminder(ctx: Context, e: Store.Ev) {
        if (!Prefs(ctx).remindOn || e.allDay) return
        val at = e.start - 3600_000L
        if (at <= System.currentTimeMillis() + 60_000L) return
        val p = pi(ctx, REMIND, (e.id.hashCode() and 0x7ffffff) + 10) {
            putExtra("title", e.title); putExtra("start", e.start); putExtra("location", e.location)
        }
        set(ctx, at, p)
    }

    private fun noteReq(id: Long) = ((id % 100_000_000L).toInt() and 0x7ffffff) + 500

    /** "10분 뒤에 알려 줘" 같은 알림 */
    fun scheduleNote(ctx: Context, r: Notes.Remind) {
        try {
            val viaClock = r.ring && r.clock
            val p = pi(ctx, NOTE, noteReq(r.id)) { putExtra("id", r.id); putExtra("text", r.text); putExtra("ring", r.ring) }
            if (viaClock) {
                // 시계 앱에 맡긴 알람. 놓치는 것보다 두 번 울리는 쪽이 낫다는 원칙으로:
                // 루나의 예비 알람은 처음부터 정확한 시각(3초 뒤)에 걸어 두고, 따로 20초 전에 시계 앱을 확인해서
                // 같은 분에 시계 앱 알람이 있을 때만 예비 알람을 뺀다. 확인이 늦거나 실패하면 예비 알람이 그대로 울린다.
                val ringAt = r.at + 3000L
                try {
                    val show = PendingIntent.getActivity(ctx, 3, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    am(ctx).setAlarmClock(AlarmManager.AlarmClockInfo(ringAt, show), p)
                } catch (e: Exception) { Store.log(ctx, "⚠️ 알람 시계 방식 예약이 안 돼서 일반 예약으로 걸었어요 · " + e.javaClass.simpleName); set(ctx, ringAt, p) }
                val chk = pi(ctx, CHECK, noteReq(r.id)) { putExtra("id", r.id); putExtra("at", r.at) }
                val chkAt = r.at - 20_000L
                if (chkAt > System.currentTimeMillis() + 3000L) set(ctx, chkAt, chk) else try { am(ctx).cancel(chk) } catch (e: Exception) { }
                return
            }
            if (r.ring && !r.text.contains("타이머")) {
                // 소리가 울리는 알람: 휴대폰이 깊이 잠들어 있어도 정확한 시각에 깨운다 (상태 표시줄에 알람 표시도 뜬다)
                try {
                    val show = PendingIntent.getActivity(ctx, 3, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    am(ctx).setAlarmClock(AlarmManager.AlarmClockInfo(r.at, show), p)
                    return
                } catch (e: Exception) { Store.log(ctx, "⚠️ 알람 시계 방식 예약이 안 돼서 일반 예약으로 걸었어요 · " + e.javaClass.simpleName) }
            }
            set(ctx, r.at, p)
        } catch (e: Exception) { Store.log(ctx, "⚠️ 알림 예약 실패 · " + e.javaClass.simpleName) }
    }

    fun cancelNote(ctx: Context, id: Long) {
        try { am(ctx).cancel(pi(ctx, NOTE, noteReq(id))) } catch (e: Exception) { }
        try { am(ctx).cancel(pi(ctx, CHECK, noteReq(id))) } catch (e: Exception) { }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                Alarms.rescheduleAll(ctx)
                // 마이크 서비스는 백그라운드에서 시작할 수 없어서, 한 번 눌러 달라고 알린다
                try {
                    if (WakeService.ENABLED && Prefs(ctx).wakeOn && !WakeService.running)
                        Notifier.post(ctx, Notifier.CH_POPUP, "wakeboot", "“헤이 " + Prefs(ctx).lunaName + "” 다시 켜기", "휴대폰이 다시 켜져서 듣기가 멈췄어요. 눌러 주면 다시 켜져요.", "네, 다시 듣고 있을게요.")
                } catch (e: Exception) { }
            }
            Alarms.MORNING, Alarms.EVENING -> {
                val evening = intent.action == Alarms.EVENING
                // 다음 날 브리핑부터 먼저 걸어 둔다 (아래 작업이 중간에 끊겨도 이어지도록)
                Alarms.scheduleBriefings(ctx)
                val pending = goAsync()
                Thread {
                    try {
                        val text = Brain.briefing(ctx, evening)
                        Notifier.post(ctx, Notifier.CH_BRIEF, if (evening) "evening" else "morning",
                            if (evening) "🌙 저녁 마무리 브리핑" else "☀️ 아침 브리핑", text, text)
                    } catch (e: Exception) { }
                    try { pending.finish() } catch (e: Exception) { }
                }.start()
            }
            Alarms.REMIND -> {
                val title = intent.getStringExtra("title") ?: return
                val start = intent.getLongExtra("start", 0L)
                val loc = intent.getStringExtra("location") ?: ""
                val text = "1시간 뒤 " + Fmt.time(start) + "에 " + title + " 일정이 있어요." + if (loc.isNotBlank()) " 장소는 $loc 이에요." else ""
                Notifier.post(ctx, Notifier.CH_BRIEF, "remind$start", "⏰ 곧 일정이 있어요", text, text, loc)
            }
            Alarms.CHECK -> {
                val id = intent.getLongExtra("id", 0L)
                val at = intent.getLongExtra("at", 0L)
                val now = System.currentTimeMillis()
                // 확인이 늦게 깨어났으면(이미 울릴 시각) 아무것도 하지 않는다. 예비 알람이 울린다.
                if (now < at - 2000L && Alarms.clockHas(ctx, at)) {
                    Store.log(ctx, "⏰ 시계 앱 알람 확인 · " + Fmt.time(at) + " (루나 예비 알람은 뺐어요)")
                    try { Notes.fired(ctx, id) } catch (e: Exception) { }
                } else Store.log(ctx, "⏰ 시계 앱 알람을 확인하지 못해서 루나도 울려요 · " + Fmt.time(at))
            }
            Alarms.NOTE -> {
                val text = intent.getStringExtra("text") ?: return
                val id = intent.getLongExtra("id", 0L)
                if (intent.getBooleanExtra("ring", false)) {
                    // '헤이 루나'가 마이크를 쓰는 중이면 알람 소리가 묻힐 수 있어서, 먼저 비키게 하고 울린다
                    WakeService.quietUntil = System.currentTimeMillis() + 10 * 60_000L
                    WakeService.yieldMic()
                    ListenActivity.yieldMic()
                    if (WakeService.running || ListenActivity.alive) {
                        val pr = goAsync()
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            try { Notifier.ring(ctx, id, text) } catch (e: Exception) { }
                            try { pr.finish() } catch (e: Exception) { }
                        }, 700)
                    } else Notifier.ring(ctx, id, text)
                }
                else Notifier.post(ctx, Notifier.CH_POPUP, "note$id", "⏰ 알려 달라고 하신 시간이에요", text, "알려 달라고 하신 시간이에요. $text")
                try { Notes.fired(ctx, id) } catch (e: Exception) { }
            }
        }
    }
}
