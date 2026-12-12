package com.luna.app

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Fmt {
    private val ko = Locale.KOREAN

    fun now(): String = SimpleDateFormat("yyyy-MM-dd HH:mm (EEEE)", ko).format(Date())

    private fun dayStart(t: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = t
        c.set(Calendar.HOUR_OF_DAY, 12); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    fun dayLabel(t: Long): String {
        val diff = Math.round((dayStart(t) - dayStart(System.currentTimeMillis())) / 86_400_000.0).toInt()
        val base = SimpleDateFormat("M월 d일 (E)", ko).format(Date(t))
        return when (diff) {
            0 -> "오늘 $base"
            1 -> "내일 $base"
            2 -> "모레 $base"
            else -> base
        }
    }

    fun time(t: Long): String {
        val c = Calendar.getInstance()
        c.timeInMillis = t
        val ampm = if (c.get(Calendar.AM_PM) == Calendar.AM) "오전" else "오후"
        var h = c.get(Calendar.HOUR)
        if (h == 0) h = 12
        val m = c.get(Calendar.MINUTE)
        return if (m == 0) "$ampm ${h}시" else "$ampm ${h}시 ${m}분"
    }

    fun when_(t: Long, allDay: Boolean): String = if (allDay) dayLabel(t) + " 하루 종일" else dayLabel(t) + " " + time(t)

    fun parse(s: String): Long? {
        val pats = listOf("yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd HH:mm", "yyyy-MM-dd")
        for (p in pats) {
            try {
                val f = SimpleDateFormat(p, Locale.US)
                f.isLenient = false
                return f.parse(s.trim())?.time
            } catch (e: Exception) { }
        }
        return null
    }

    fun clock(t: Long): String = SimpleDateFormat("HH:mm", ko).format(Date(t))
}
