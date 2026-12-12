package com.luna.app

import android.content.Context

class Prefs(ctx: Context) {
    companion object {
        const val DEFAULT_MODEL = "gemini-flash-lite-latest"
    }

    private val p = ctx.getSharedPreferences("luna", Context.MODE_PRIVATE)

    var apiKey: String
        get() = p.getString("apiKey", "") ?: ""
        set(v) = p.edit().putString("apiKey", v.trim()).apply()
    var model: String
        get() {
            val m = p.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
            return if (m.isBlank() || m == "gemini-2.5-flash") DEFAULT_MODEL else m
        }
        set(v) = p.edit().putString("model", v.trim()).apply()
    var voiceKind: String
        get() = p.getString("voiceKind", "phone") ?: "phone"
        set(v) = p.edit().putString("voiceKind", v).apply()
    var azureKey: String
        get() = p.getString("azureKey", "") ?: ""
        set(v) = p.edit().putString("azureKey", v.trim()).apply()
    var azureRegion: String
        get() = p.getString("azureRegion", "koreacentral") ?: "koreacentral"
        set(v) = p.edit().putString("azureRegion", v.trim().ifBlank { "koreacentral" }).apply()
    var azureVoice: String
        get() = p.getString("azureVoice", "ko-KR-SunHiNeural") ?: "ko-KR-SunHiNeural"
        set(v) = p.edit().putString("azureVoice", v).apply()
    var ttsEngine: String
        get() = p.getString("ttsEngine", "") ?: ""
        set(v) = p.edit().putString("ttsEngine", v).apply()
    var ttsVoice: String
        get() = p.getString("ttsVoice", "") ?: ""
        set(v) = p.edit().putString("ttsVoice", v).apply()
    var rate: Float
        get() = p.getFloat("rate", 1.05f)
        set(v) = p.edit().putFloat("rate", v).apply()
    var pitch: Float
        get() = p.getFloat("pitch", 1.0f)
        set(v) = p.edit().putFloat("pitch", v).apply()
    var detectOn: Boolean
        get() = p.getBoolean("detectOn", true)
        set(v) = p.edit().putBoolean("detectOn", v).apply()
    var myName: String
        get() = p.getString("myName", "") ?: ""
        set(v) = p.edit().putString("myName", v.trim()).apply()
    var importantRooms: String
        get() = p.getString("importantRooms", "") ?: ""
        set(v) = p.edit().putString("importantRooms", v.trim()).apply()
    var urgentOn: Boolean
        get() = p.getBoolean("urgentOn", true)
        set(v) = p.edit().putBoolean("urgentOn", v).apply()
    var smishOn: Boolean
        get() = p.getBoolean("smishOn", true)
        set(v) = p.edit().putBoolean("smishOn", v).apply()
    var morningOn: Boolean
        get() = p.getBoolean("morningOn", true)
        set(v) = p.edit().putBoolean("morningOn", v).apply()
    var eveningOn: Boolean
        get() = p.getBoolean("eveningOn", true)
        set(v) = p.edit().putBoolean("eveningOn", v).apply()
    var morningTime: String
        get() = p.getString("morningTime", "07:30") ?: "07:30"
        set(v) = p.edit().putString("morningTime", v.trim()).apply()
    var eveningTime: String
        get() = p.getString("eveningTime", "21:30") ?: "21:30"
        set(v) = p.edit().putString("eveningTime", v.trim()).apply()
    var remindOn: Boolean
        get() = p.getBoolean("remindOn", true)
        set(v) = p.edit().putBoolean("remindOn", v).apply()

    var lunaName: String
        get() = p.getString("lunaName", "루나") ?: "루나"
        set(v) = p.edit().putString("lunaName", v.trim().ifBlank { "루나" }).apply()

    var pcMac: String
        get() = p.getString("pcMac", "") ?: ""
        set(v) = p.edit().putString("pcMac", v.trim()).apply()
    /** 알람을 삼성 시계 앱에도 등록할지 */
    var clockAlarm: Boolean
        get() = p.getBoolean("clockAlarm", false)
        set(v) = p.edit().putBoolean("clockAlarm", v).apply()
    /** 예전 판이 따로 적어 두던 시계 앱 알람 표시 (읽기만 한다. 지금은 알람 자체에 적는다) */
    fun oldClockIds(): Set<String> = p.getStringSet("clockIds", emptySet()) ?: emptySet()
    var bargeIn: Boolean
        get() = p.getBoolean("bargeIn", true)
        set(v) = p.edit().putBoolean("bargeIn", v).apply()
    /** 노래나 영상이 나오는 중에도 부르는 말을 들을지 */
    var wakeOnMusic: Boolean
        get() = p.getBoolean("wakeOnMusic", true)
        set(v) = p.edit().putBoolean("wakeOnMusic", v).apply()
    /** 메시지를 보내기 전에 "~라고 보낼까요?" 하고 물어볼지 */
    var sendAsk: Boolean
        get() = p.getBoolean("sendAsk", false)
        set(v) = p.edit().putBoolean("sendAsk", v).apply()
    /** "집으로 가자", "회사로 안내해 줘"에 쓸 주소 (휴대폰 안에만 저장) */
    var homeAddr: String
        get() = p.getString("homeAddr", "") ?: ""
        set(v) = p.edit().putString("homeAddr", v.trim()).apply()
    var workAddr: String
        get() = p.getString("workAddr", "") ?: ""
        set(v) = p.edit().putString("workAddr", v.trim()).apply()
    var wakeOn: Boolean
        get() = p.getBoolean("wakeOn", false)
        set(v) = p.edit().putBoolean("wakeOn", v).apply()
    var adCleanOn: Boolean
        get() = p.getBoolean("adCleanOn", false)
        set(v) = p.edit().putBoolean("adCleanOn", v).apply()
    var lastReadAt: Long
        get() = p.getLong("lastReadAt", 0L)
        set(v) = p.edit().putLong("lastReadAt", v).apply()

    private fun clean(name: String) = name.replace(",", " ").trim()

    fun nameList(): List<String> = myName.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    fun addName(name: String) {
        val n = clean(name)
        if (n.isEmpty() || nameList().contains(n)) return
        myName = (nameList() + n).joinToString(", ")
    }

    fun removeName(name: String) { myName = nameList().filter { it != name }.joinToString(", ") }

    /** 등록한 카톡방(또는 사람). key는 방 이름의 일부, alias는 내가 부르는 이름들, tone은 답장 말투. */
    class Room(val key: String, var alias: String, var tone: String, var important: Boolean, var phone: String = "") {
        fun aliases(): List<String> = alias.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        fun toneName(): String = when (tone) { "banmal" -> "반말"; "jondaet" -> "존댓말"; "formal" -> "격식 있는 존댓말"; else -> "자동 (상대 말투에 맞춤)" }
        fun matches(room: String) = room.contains(key)
    }

    fun rooms(): List<Room> {
        val list = ArrayList<Room>()
        try {
            val a = org.json.JSONArray(p.getString("rooms", "[]") ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val k = o.optString("key").trim()
                if (k.isNotEmpty()) list.add(Room(k, o.optString("alias"), o.optString("tone", "auto"), o.optBoolean("important", false), o.optString("phone")))
            }
        } catch (e: Exception) { }
        // 예전 버전의 '중요한 방' 목록을 옮겨 온다
        val old = importantRooms.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (old.isNotEmpty()) {
            for (o in old) if (list.none { it.key == o }) list.add(Room(o, "", "auto", true))
            saveRooms(list)
            importantRooms = ""
        }
        return list
    }

    fun saveRooms(list: List<Room>) {
        val a = org.json.JSONArray()
        for (r in list) a.put(org.json.JSONObject().put("key", r.key).put("alias", r.alias).put("tone", r.tone).put("important", r.important).put("phone", r.phone))
        p.edit().putString("rooms", a.toString()).apply()
    }

    /** 방을 등록하거나, 이미 있으면 내용을 고친다. */
    fun putRoom(key: String, alias: String? = null, tone: String? = null, important: Boolean? = null, phone: String? = null) {
        val k = key.trim()
        if (k.isEmpty()) return
        val list = ArrayList(rooms())
        var r = list.firstOrNull { it.key == k }
        if (r == null) { r = Room(k, "", "auto", false); list.add(r) }
        if (alias != null) r.alias = alias.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(", ")
        if (tone != null) r.tone = tone
        if (important != null) r.important = important
        if (phone != null) r.phone = phone.replace(Regex("[^0-9+]"), "")
        saveRooms(list)
    }

    fun removeRoom(key: String) { saveRooms(rooms().filter { it.key != key }) }

    /** 방 이름에 맞는 등록 정보 */
    fun roomFor(room: String): Room? = rooms().filter { it.matches(room) }.maxByOrNull { it.key.length }

    /** 말 속에 방 이름이나 부르는 이름이 나오면 그 등록 정보를 돌려준다. */
    fun roomsSpoken(q: String): List<Room> {
        val x = q.replace(" ", "")
        return rooms().filter { r -> (listOf(r.key) + r.aliases()).any { it.length >= 2 && x.contains(it.replace(" ", "").removeSuffix("방")) } }
    }

    fun toneCode(word: String): String = when {
        word.contains("반말") -> "banmal"
        word.contains("격식") -> "formal"
        word.contains("존댓") || word.contains("존대") -> "jondaet"
        else -> "auto"
    }

    /** 중요한 방 이름들 (팝업으로 알림) */
    fun roomList(): List<String> = rooms().filter { it.important }.map { it.key }
}
