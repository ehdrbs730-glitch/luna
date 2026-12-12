package com.luna.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 메모 · 할 일 · 장보기 목록 · 몇 분 뒤 알림. 모두 휴대폰 안에만 저장한다. */
object Notes {
    class Note(val id: Long, val kind: String, val text: String)
    /** clock: 시계 앱에도 등록을 맡긴 알람인지 (루나는 예비로 들고 있다). 되풀이로 넘어갈 때도 함께 넘어간다. */
    class Remind(val id: Long, val at: Long, val text: String, val ring: Boolean = false, val rep: Int = 0, val clock: Boolean = false)

    const val MEMO = "memo"
    const val TODO = "todo"
    const val SHOP = "shop"

    fun kindName(kind: String) = when (kind) { TODO -> "할 일"; SHOP -> "장보기 목록"; else -> "메모" }

    private fun read(ctx: Context, name: String): JSONArray {
        val f = File(ctx.filesDir, name)
        if (!f.exists()) return JSONArray()
        return try { JSONArray(f.readText()) } catch (e: Exception) { JSONArray() }
    }

    private fun write(ctx: Context, name: String, a: JSONArray) {
        // 쓰는 도중에 꺼져도 예전 내용이 날아가지 않게, 다른 파일에 쓴 뒤 바꿔치기한다
        val tmp = File(ctx.filesDir, "$name.tmp")
        tmp.writeText(a.toString())
        if (!tmp.renameTo(File(ctx.filesDir, name))) File(ctx.filesDir, name).writeText(a.toString())
    }

    @Synchronized
    fun all(ctx: Context): List<Note> {
        val a = read(ctx, "notes.json")
        val list = ArrayList<Note>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            list.add(Note(o.optLong("id"), o.optString("kind"), o.optString("text")))
        }
        return list
    }

    fun list(ctx: Context, kind: String) = all(ctx).filter { it.kind == kind }

    @Synchronized
    private fun save(ctx: Context, list: List<Note>) {
        val a = JSONArray()
        for (n in list.takeLast(300)) a.put(JSONObject().put("id", n.id).put("kind", n.kind).put("text", n.text))
        write(ctx, "notes.json", a)
    }

    @Synchronized
    fun add(ctx: Context, kind: String, items: List<String>): Int {
        val cur = ArrayList(all(ctx))
        var added = 0
        var id = System.currentTimeMillis()
        for (t in items.map { it.trim() }.filter { it.isNotEmpty() }) {
            if (cur.any { it.kind == kind && it.text == t }) continue
            cur.add(Note(id++, kind, t.take(300)))
            added++
        }
        save(ctx, cur)
        return added
    }

    /** word가 들어 있는 항목을 지운다. 지운 개수를 돌려준다. */
    @Synchronized
    fun remove(ctx: Context, kind: String?, word: String): Int {
        val w = word.trim()
        if (w.isEmpty()) return 0
        val cur = all(ctx)
        val keep = cur.filter { !((kind == null || it.kind == kind) && it.text.contains(w)) }
        save(ctx, keep)
        return cur.size - keep.size
    }

    @Synchronized
    fun removeId(ctx: Context, id: Long) { save(ctx, all(ctx).filter { it.id != id }) }

    @Synchronized
    fun clear(ctx: Context, kind: String): Int {
        val cur = all(ctx)
        val keep = cur.filter { it.kind != kind }
        save(ctx, keep)
        return cur.size - keep.size
    }

    // ---------- 알림 예약 ----------

    @Synchronized
    fun reminders(ctx: Context): List<Remind> {
        val a = read(ctx, "reminders.json")
        val list = ArrayList<Remind>()
        val old = try { Prefs(ctx).oldClockIds() } catch (e: Exception) { emptySet<String>() }     // 0.5~0.6에서 따로 적어 두던 것을 옮겨 온다
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val id = o.optLong("id")
            list.add(Remind(id, o.optLong("at"), o.optString("text"), o.optBoolean("ring", false), o.optInt("rep", 0),
                if (o.has("clock")) o.optBoolean("clock", false) else old.contains(id.toString())))
        }
        return list.sortedBy { it.at }
    }

    @Synchronized
    private fun saveReminders(ctx: Context, list: List<Remind>) {
        val a = JSONArray()
        for (r in list) a.put(JSONObject().put("id", r.id).put("at", r.at).put("text", r.text).put("ring", r.ring).put("rep", r.rep).put("clock", r.clock))
        write(ctx, "reminders.json", a)
    }

    @Synchronized
    fun addReminder(ctx: Context, at: Long, text: String, ring: Boolean = false, rep: Int = 0): Remind {
        val now = System.currentTimeMillis()
        val keep = reminders(ctx).filter { it.at > now - 60_000L || it.rep > 0 }
        var id = now
        while (keep.any { it.id == id }) id++          // 같은 순간에 두 개를 넣어도 서로 덮어쓰지 않게
        val r = Remind(id, at, text.take(200), ring, rep)
        saveReminders(ctx, keep + r)
        Alarms.scheduleNote(ctx, r)
        return r
    }

    /** 시계 앱에 맡긴 알람으로 표시하고 예약을 다시 건다 */
    @Synchronized
    fun markClock(ctx: Context, id: Long): Remind? {
        val all = reminders(ctx)
        val r = all.firstOrNull { it.id == id } ?: return null
        val n = Remind(r.id, r.at, r.text, r.ring, r.rep, true)
        saveReminders(ctx, all.filter { it.id != id } + n)
        Alarms.cancelNote(ctx, id)
        Alarms.scheduleNote(ctx, n)
        return n
    }

    /** 되풀이(1: 매일, 2: 평일, 3: 주말)의 다음 시각 */
    fun nextAt(at: Long, rep: Int): Long {
        val c = java.util.Calendar.getInstance()
        c.timeInMillis = at
        val now = System.currentTimeMillis()
        var guard = 0
        do {
            c.add(java.util.Calendar.DAY_OF_YEAR, 1)
            val d = c.get(java.util.Calendar.DAY_OF_WEEK)
            val weekend = d == java.util.Calendar.SATURDAY || d == java.util.Calendar.SUNDAY
            val ok = when (rep) { 2 -> !weekend; 3 -> weekend; else -> true }
            guard++
        } while ((c.timeInMillis <= now + 30_000L || !ok) && guard < 800)
        return c.timeInMillis
    }

    /** 울린 뒤: 되풀이면 다음 날로 넘기고, 아니면 지운다. */
    @Synchronized
    fun fired(ctx: Context, id: Long) {
        val all = reminders(ctx)
        val r = all.firstOrNull { it.id == id } ?: return
        if (r.rep <= 0) { removeReminder(ctx, id); return }
        if (r.at > System.currentTimeMillis() + 60_000L) return      // 이미 다음 날로 넘겨 둔 것
        val n = Remind(r.id, nextAt(r.at, r.rep), r.text, r.ring, r.rep, r.clock)
        saveReminders(ctx, all.filter { it.id != id } + n)
        Alarms.scheduleNote(ctx, n)
    }

    fun repWord(rep: Int) = when (rep) { 1 -> "매일 "; 2 -> "평일마다 "; 3 -> "주말마다 "; else -> "" }
    fun repOf(q: String) = when {
        Regex("평일이니까|평일이라|평일인데").containsMatchIn(q) -> 0
        Regex("평일|주중").containsMatchIn(q) -> 2
        Regex("주말(마다|에는|엔|에 ?매)").containsMatchIn(q) -> 3
        Regex("매일|날마다|맨날|매 ?(아침|저녁|밤)|(아침|저녁|밤)마다").containsMatchIn(q) -> 1
        else -> 0
    }

    @Synchronized
    fun removeReminder(ctx: Context, id: Long) {
        saveReminders(ctx, reminders(ctx).filter { it.id != id })
        Alarms.cancelNote(ctx, id)
    }
}
