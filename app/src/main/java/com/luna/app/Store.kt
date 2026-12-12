package com.luna.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object Store {
    class Msg(val time: Long, val app: String, val room: String, val sender: String, val text: String, val key: String = "")

    class Ev(
        val id: String,
        val title: String,
        val start: Long,
        val end: Long,
        val allDay: Boolean,
        val location: String,
        val action: String,
        val source: String,
        var status: String,
        val who: String = "",
        val what: String = "",
        val prep: String = "",
        val origin: String = "",
        var calId: Long = 0L
    )

    private fun file(ctx: Context, name: String) = File(ctx.filesDir, name)

    private fun readArr(ctx: Context, name: String): JSONArray {
        val f = file(ctx, name)
        if (!f.exists()) return JSONArray()
        return try { JSONArray(f.readText()) } catch (e: Exception) { JSONArray() }
    }

    /** 임시 파일에 쓰고 바꿔치기해서, 쓰는 도중에 꺼져도 기록이 날아가지 않게 한다. */
    private fun writeArr(ctx: Context, name: String, a: JSONArray) {
        val tmp = file(ctx, "$name.tmp")
        tmp.writeText(a.toString())
        if (!tmp.renameTo(file(ctx, name))) file(ctx, name).writeText(a.toString())
    }

    @Synchronized
    fun addMsg(ctx: Context, m: Msg): Boolean {
        val a = readArr(ctx, "msgs.json")
        // 알림마다 고유한 표시(key)가 있으면 더 멀리까지 살펴서 같은 알림이 다시 올라온 것을 거른다
        val from = maxOf(0, a.length() - (if (m.key.isNotEmpty()) 300 else 30))
        for (i in from until a.length()) {
            val o = a.getJSONObject(i)
            if (o.optString("room") != m.room || o.optString("text") != m.text || o.optString("sender") != m.sender) continue
            // 같은 알림이 다시 올라온 것만 거른다. 같은 말을 또 보낸 것은 새 메시지로 본다.
            val k = o.optString("k")
            if (m.key.isNotEmpty() && k.isNotEmpty()) { if (k == m.key && Math.abs(m.time - o.optLong("time")) < 12 * 3600_000L) return false }
            else if (Math.abs(m.time - o.optLong("time")) < 4000L) return false
        }
        a.put(JSONObject().put("time", m.time).put("app", m.app).put("room", m.room).put("sender", m.sender).put("text", m.text).put("k", m.key))
        val out = JSONArray()
        val start = maxOf(0, a.length() - 1000)
        for (i in start until a.length()) out.put(a.get(i))
        writeArr(ctx, "msgs.json", out)
        return true
    }

    @Synchronized
    fun recent(ctx: Context, n: Int): List<Msg> {
        val a = readArr(ctx, "msgs.json")
        val list = ArrayList<Msg>()
        val from = maxOf(0, a.length() - n)
        for (i in from until a.length()) {
            val o = a.getJSONObject(i)
            list.add(Msg(o.optLong("time"), o.optString("app"), o.optString("room"), o.optString("sender"), o.optString("text")))
        }
        return list
    }

    @Synchronized
    fun msgCount(ctx: Context): Int = readArr(ctx, "msgs.json").length()

    private fun evToJson(e: Ev) = JSONObject().put("id", e.id).put("title", e.title).put("start", e.start)
        .put("end", e.end).put("allDay", e.allDay).put("location", e.location).put("action", e.action)
        .put("source", e.source).put("status", e.status)
        .put("who", e.who).put("what", e.what).put("prep", e.prep).put("origin", e.origin).put("calId", e.calId)

    private fun evFromJson(o: JSONObject) = Ev(o.optString("id"), o.optString("title"), o.optLong("start"),
        o.optLong("end"), o.optBoolean("allDay"), o.optString("location"), o.optString("action"),
        o.optString("source"), o.optString("status"),
        o.optString("who"), o.optString("what"), o.optString("prep"), o.optString("origin"), o.optLong("calId"))

    @Synchronized
    fun putEv(ctx: Context, e: Ev) {
        val a = readArr(ctx, "events.json")
        val out = JSONArray()
        val from = maxOf(0, a.length() - 100)
        for (i in from until a.length()) {
            val o = a.getJSONObject(i)
            if (o.optString("id") != e.id) out.put(o)
        }
        out.put(evToJson(e))
        writeArr(ctx, "events.json", out)
    }

    @Synchronized
    fun getEv(ctx: Context, id: String): Ev? {
        val a = readArr(ctx, "events.json")
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            if (o.optString("id") == id) return evFromJson(o)
        }
        return null
    }

    @Synchronized
    fun events(ctx: Context): List<Ev> {
        val a = readArr(ctx, "events.json")
        val list = ArrayList<Ev>()
        for (i in 0 until a.length()) list.add(evFromJson(a.getJSONObject(i)))
        return list.reversed()
    }

    fun latestPending(ctx: Context, withinMs: Long): Ev? {
        val now = System.currentTimeMillis()
        return events(ctx).firstOrNull { it.status == "pending" && now - (it.id.toLongOrNull() ?: 0L) < withinMs }
    }

    @Synchronized
    fun log(ctx: Context, line: String) {
        try {
            val a = readArr(ctx, "log.json")
            a.put(Fmt.clock(System.currentTimeMillis()) + "  " + line.take(160))
            val out = JSONArray()
            val from = maxOf(0, a.length() - 150)
            for (i in from until a.length()) out.put(a.get(i))
            writeArr(ctx, "log.json", out)
        } catch (e: Exception) { }
    }

    @Synchronized
    fun logs(ctx: Context): List<String> {
        val a = readArr(ctx, "log.json")
        val list = ArrayList<String>()
        for (i in 0 until a.length()) list.add(a.optString(i))
        return list.reversed()
    }
}
