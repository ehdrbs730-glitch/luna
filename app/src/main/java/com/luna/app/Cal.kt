package com.luna.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import java.util.TimeZone

object Cal {
    const val MARK = "(루나가 저장한 일정)"

    class Item(val begin: Long, val end: Long, val title: String, val location: String, val id: Long, val allDay: Boolean = false)

    fun calendarId(ctx: Context): Long? {
        val proj = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY)
        val sel = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL}>=${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR} AND ${CalendarContract.Calendars.VISIBLE}=1"
        var first: Long? = null
        try {
            ctx.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, proj, sel, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    if (first == null) first = id
                    if (c.getInt(1) == 1) return id
                }
            }
        } catch (e: Exception) { return null }
        return first
    }

    fun insert(ctx: Context, e: Store.Ev): Long? {
        val calId = calendarId(ctx) ?: return null
        val v = ContentValues()
        v.put(CalendarContract.Events.CALENDAR_ID, calId)
        v.put(CalendarContract.Events.TITLE, e.title)
        if (e.allDay) {
            // 하루 종일 일정은 UTC 자정 기준으로 넣어야 날짜가 밀리지 않는다
            val s0 = e.start + TimeZone.getDefault().getOffset(e.start)
            val days = maxOf(1L, (e.end - e.start + 3600_000L) / 86_400_000L)
            v.put(CalendarContract.Events.DTSTART, s0)
            v.put(CalendarContract.Events.DTEND, s0 + days * 86_400_000L)
        } else {
            v.put(CalendarContract.Events.DTSTART, e.start)
            v.put(CalendarContract.Events.DTEND, e.end)
        }
        v.put(CalendarContract.Events.EVENT_LOCATION, e.location)
        val d = StringBuilder()
        if (e.who.isNotBlank()) d.append("👤 누구와: ").append(e.who).append("\n")
        d.append("🕖 언제: ").append(Fmt.when_(e.start, e.allDay))
        if (!e.allDay) d.append(" ~ ").append(Fmt.time(e.end))
        d.append("\n")
        if (e.location.isNotBlank()) d.append("📍 어디서: ").append(e.location).append("\n")
        if (e.what.isNotBlank()) d.append("📝 무엇을: ").append(e.what).append("\n")
        if (e.prep.isNotBlank()) d.append("🎒 준비/참고: ").append(e.prep).append("\n")
        d.append("💬 원문: ").append(e.source).append("\n")
        if (e.origin.isNotBlank()) d.append("📱 출처: ").append(e.origin).append("\n")
        d.append(MARK)
        v.put(CalendarContract.Events.DESCRIPTION, d.toString())
        if (e.allDay) {
            v.put(CalendarContract.Events.ALL_DAY, 1)
            v.put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
        } else {
            v.put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        }
        return try {
            val uri = ctx.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v) ?: return null
            ContentUris.parseId(uri)
        } catch (ex: Exception) { null }
    }

    fun between(ctx: Context, from: Long, to: Long): List<Item> {
        val list = ArrayList<Item>()
        val proj = arrayOf(CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.TITLE, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.ALL_DAY)
        try {
            CalendarContract.Instances.query(ctx.contentResolver, proj, from, to)?.use { c ->
                while (c.moveToNext()) {
                    var bg = c.getLong(0)
                    var en = c.getLong(1)
                    val all = c.getInt(5) == 1
                    if (all) {
                        // 하루 종일 일정은 UTC 자정으로 들어 있으므로 이곳 시간으로 옮긴다
                        bg -= TimeZone.getDefault().getOffset(bg)
                        en -= TimeZone.getDefault().getOffset(en)
                    }
                    if (en > from && bg < to) list.add(Item(bg, en, c.getString(2) ?: "", c.getString(3) ?: "", c.getLong(4), all))
                }
            }
        } catch (e: Exception) { }
        return list.sortedBy { it.begin }
    }

    fun overlaps(ctx: Context, from: Long, to: Long): List<Item> =
        between(ctx, from, to).filter { !it.allDay && it.begin < to && it.end > from }

    fun deleteId(ctx: Context, id: Long): Int = try {
        ctx.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), null, null)
    } catch (e: Exception) { 0 }

    /** 루나가 저장한 일정만 지운다. 다른 일정은 건드리지 않는다. */
    fun deleteLuna(ctx: Context, e: Store.Ev): Int {
        var n = 0
        val day = 12 * 3600_000L
        val mine = Store.events(ctx).filter {
            it.status == "saved" && it.calId > 0 && Math.abs(it.start - e.start) < day &&
                (it.start == e.start || (e.who.isNotBlank() && it.who == e.who) || it.title == e.title)
        }
        for (m in mine) {
            n += deleteId(ctx, m.calId)
            m.status = "deleted"
            Store.putEv(ctx, m)
        }
        if (n > 0) return n
        // 예전 버전에서 저장한 일정: 시작 시간이 같고 루나 표시가 있는 것만
        try {
            val ids = ArrayList<Long>()
            ctx.contentResolver.query(CalendarContract.Events.CONTENT_URI, arrayOf(CalendarContract.Events._ID),
                "${CalendarContract.Events.DTSTART}=? AND ${CalendarContract.Events.DESCRIPTION} LIKE ? AND ${CalendarContract.Events.DELETED}=0",
                arrayOf(e.start.toString(), "%$MARK%"), null)?.use { c -> while (c.moveToNext()) ids.add(c.getLong(0)) }
            for (id in ids) n += deleteId(ctx, id)
        } catch (ex: Exception) { }
        return n
    }
}
