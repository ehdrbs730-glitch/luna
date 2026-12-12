package com.luna.app

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract.CommonDataKinds.Phone as CPhone
import android.provider.MediaStore
import android.view.KeyEvent
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.Calendar

/** 휴대폰 기능을 직접 움직이는 동작들. 말로 시킨 것을 AI 없이 바로 처리한다. */
object Actions {
    /** 대답을 다 말한 뒤에 열 화면 (다른 앱, 전화 등). ListenActivity가 꺼내 쓴다. */
    // 대답 하나에 딸린 결과다. 대답을 만든 스레드만 보게 해서, 늦게 끝난 이전 대답의 결과가 새 대화에 섞이지 않게 한다.
    private val tlLaunch = ThreadLocal<Intent?>()
    private val tlClose = ThreadLocal<Boolean>()
    private val tlNoClock = ThreadLocal<Boolean>()
    private val tlGate = ThreadLocal<SaveGate?>()

    /**
     * 요청 하나의 '취소'와 '저장 시작' 중 먼저 일어난 쪽만 인정한다.
     * 일정 해석처럼 인터넷을 기다리는 동안 사용자가 다시 말하기를 누르면, 늦게 끝난 이전 요청이 저장하지 못하게 막는다.
     */
    class SaveGate {
        private val state = java.util.concurrent.atomic.AtomicInteger(0)      // 0 기다림, 1 취소됨, 2 저장 시작
        fun cancel() = state.compareAndSet(0, 1)
        fun beginSave() = state.compareAndSet(0, 2) || state.get() == 2
        val cancelled: Boolean get() = state.get() == 1
    }
    /** 이 대답을 만드는 요청의 문. 없으면(검사기, 알림 버튼 등) 항상 저장할 수 있다. */
    var gate: SaveGate?
        get() = tlGate.get()
        set(v) = tlGate.set(v)
    /** 되돌릴 수 없는 일을 하기 직전에 부른다. false면 사용자가 그사이 취소한 것이다. */
    fun beginSave(): Boolean = gate?.beginSave() ?: true
    var launch: Intent?
        get() = tlLaunch.get()
        set(v) = tlLaunch.set(v)
    /** 이 대답에서는 시계 앱 화면을 열 수 없다 (화면 없이 대화하는 중) */
    var noClock: Boolean
        get() = tlNoClock.get() == true
        set(v) = tlNoClock.set(v)

    /** 대답한 뒤 루나 화면을 닫을지 (음악을 조작한 뒤에는 계속 듣지 않는다) */
    var closeAfter: Boolean
        get() = tlClose.get() == true
        set(v) = tlClose.set(v)

    /** 알람이나 타이머를 끄는 것은 시계 앱만 할 수 있어서 그 화면을 열어 준다. */
    fun showClock(timer: Boolean): String {
        launch = Intent(if (timer) AlarmClock.ACTION_SHOW_TIMERS else AlarmClock.ACTION_SHOW_ALARMS)
        return if (timer) "타이머를 끄는 건 시계 앱에서만 돼요. 타이머 화면을 열게요." else "알람을 끄거나 지우는 건 시계 앱에서만 돼요. 알람 화면을 열게요."
    }

    private val num = Regex("[0-9]+")
    private val koNum = mapOf("한" to 1, "두" to 2, "세" to 3, "네" to 4, "다섯" to 5, "여섯" to 6, "일곱" to 7, "여덟" to 8, "아홉" to 9, "열" to 10,
        "열한" to 11, "열두" to 12, "일" to 1, "이" to 2, "삼" to 3, "사" to 4, "오" to 5, "육" to 6, "칠" to 7, "팔" to 8, "구" to 9, "십" to 10,
        "이십" to 20, "삼십" to 30, "사십" to 40, "오십" to 50, "십오" to 15, "이십오" to 25, "삼십오" to 35, "사십오" to 45)

    /** 숫자나 한글 수를 읽는다. "저녁일곱"처럼 앞에 다른 글자가 붙어 있으면 뒤쪽만 본다. */
    private fun n(s: String): Int? {
        val t = s.trim()
        t.toIntOrNull()?.let { return it }
        for (k in minOf(3, t.length) downTo 1) koNum[t.takeLast(k)]?.let { return it }
        return null
    }

    private const val N = "([0-9]+|[가-힣]{1,3})"

    fun has(ctx: Context, perm: String) = ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    // ---------- 시간 표현 ----------

    /** "10분 뒤", "한 시간 반 있다가", "30초 후" → 밀리초. 없으면 null */
    fun relativeMs(q: String): Long? {
        if (Regex("(시간|분|초)( ?반)? ?(뒤|후|있다가|이따)").containsMatchIn(q)) return durationMs(q)
        // "이따 3시 30분에"는 시각이지 기간이 아니다
        if (Regex("있다가|이따").containsMatchIn(q) && clockTime(q) == null) return durationMs(q)
        return null
    }

    /** "1시간 30분", "10분", "45초" → 밀리초 */
    fun durationMs(q: String): Long? {
        var ms = 0L
        for (m in Regex("$N ?시간 ?(반)?").findAll(q)) { val v = n(m.groupValues[1]) ?: continue; ms += v * 3600_000L; if (m.groupValues[2] == "반") ms += 1800_000L; break }
        for (m in Regex("$N ?분").findAll(q)) { val v = n(m.groupValues[1]) ?: continue; ms += v * 60_000L; break }
        for (m in Regex("$N ?초").findAll(q)) { val v = n(m.groupValues[1]) ?: continue; ms += v * 1000L; break }
        return if (ms > 0) ms else null
    }

    /** "오후 7시 반", "아침 6시 30분", "7시" → (시 0~23, 분). 오전/오후가 없으면 다음에 오는 쪽으로 정한다. */
    /**
     * "7:30", "07:05"처럼 숫자로만 말한 시각을 "7시 30분" 꼴로 바꾼다.
     * "07:05", "00:05"처럼 0으로 시작하는 두 자리는 24시간 표기이므로 오전으로, "12:30"은 낮 12시로 못 박는다.
     * (13시 이상은 숫자 그대로 24시간으로 읽힌다. 앞에 오전·오후를 말했으면 그 말을 따른다.)
     */
    fun normTime(q: String): String {
        val re = Regex("(?<![0-9:])([0-9]{1,2}):([0-5][0-9])(?![0-9:])")
        return re.replace(q) { m ->
            val hs = m.groupValues[1]
            val said = Regex("(오전|오후|아침|새벽|낮|저녁|밤) ?$").containsMatchIn(q.substring(0, m.range.first))
            val ap = if (said) "" else if (hs.length == 2 && hs.startsWith("0")) "오전 " else if (hs == "12") "오후 " else ""
            ap + hs.toInt() + "시 " + m.groupValues[2].toInt() + "분"
        }
    }

    fun clockTime(q0: String, morning: Boolean = false): Pair<Int, Int>? {
        val q = normTime(q0)
        val m = Regex("(오전|오후|아침|새벽|낮|저녁|밤)? ?$N ?시(?!간) ?(?:([0-9]+|[가-힣]{1,3}) ?분|(반))?").findAll(q).firstOrNull { n(it.groupValues[2]) != null } ?: return null
        val h0 = n(m.groupValues[2]) ?: return null
        if (h0 !in 0..24) return null
        val min = if (m.groupValues[4] == "반") 30 else (if (m.groupValues[3].isNotBlank()) n(m.groupValues[3]) ?: 0 else 0)
        if (min !in 0..59) return null
        val ap = m.groupValues[1]
        val h12 = h0 % 12
        val h = when {
            h0 > 12 -> h0 % 24
            h0 == 0 -> 0                 // "0시"는 언제나 자정
            ap == "오전" || ap == "아침" || ap == "새벽" -> h12
            ap == "오후" || ap == "저녁" || ap == "낮" -> h12 + 12
            ap == "밤" -> if (h12 in 0..4) h12 else h12 + 12
            morning && (Regex("내일|모레").containsMatchIn(q) || Notes.repOf(q) > 0) -> if (h12 == 0) 12 else h12
            Regex("내일|모레").containsMatchIn(q) -> if (h12 in 1..6) h12 + 12 else if (h12 == 0) 12 else h12
            else -> {
                val c = Calendar.getInstance()
                val nowMin = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
                val am = h12 * 60 + min
                val pm = am + 720
                if (nowMin < am) h12 else if (nowMin < pm) h12 + 12 else h12
            }
        }
        return Pair(h, min)
    }

    // ---------- 알람 · 타이머 ----------

    // 알람과 타이머는 루나가 직접 울린다. (시계 앱에 맡기면 잠금 상태에서 등록이 안 되는 일이 있었다)
    fun setAlarm(ctx: Context, q: String): String {
        if (Regex("매주|[월화수목금토일]요일마다").containsMatchIn(q)) return "요일을 정해서 되풀이하는 알람은 아직 못 해요. 매일, 평일, 주말 되풀이는 돼요."
        // "1분 뒤에 알람", "30분 있다가 깨워 줘"
        val rel = relativeMs(q)
        if (rel != null && Notes.repOf(q) == 0) {
            if (rel > 7 * 86_400_000L) return "알람은 일주일 안으로만 맞출 수 있어요."
            val n0 = System.currentTimeMillis()
            if (clockOk(ctx) && rel < 23 * 3600_000L) {
                // 시계 앱은 분 단위라서 다음 분으로 올린다
                var atc = (n0 + rel + 59_999L) / 60_000L * 60_000L
                if (atc - n0 < 50_000L) atc += 60_000L
                val r = Notes.addReminder(ctx, atc, "알람", true, 0)
                toClock(ctx, r, 0)
                return Fmt.time(atc) + "에 시계 앱에 알람을 등록할게요."
            }
            val at0 = n0 + rel
            Notes.addReminder(ctx, at0, "알람", true, 0)
            return spanText(rel) + " 뒤, " + Fmt.time(at0) + "에 알람이 울리게 맞췄어요."
        }
        var t = clockTime(q, true) ?: return "몇 시에 맞출지 못 알아들었어요. 예를 들어, 아침 7시 알람 맞춰 줘, 라고 말해 주세요."
        // "7시에 깨워 줘"처럼 오전·오후를 말하지 않은 기상 알람은 아침으로 본다
        if (Regex("깨워|모닝콜|기상|일어나").containsMatchIn(q) && !Regex("오전|오후|아침|새벽|낮|저녁|밤|(1[3-9]|2[0-4]) ?시").containsMatchIn(normTime(q)) && t.first - 12 in 4..11) t = Pair(t.first - 12, t.second)
        val now = System.currentTimeMillis()
        val c = Calendar.getInstance()
        if (q.contains("모레")) c.add(Calendar.DAY_OF_YEAR, 2) else if (q.contains("내일")) c.add(Calendar.DAY_OF_YEAR, 1)
        c.set(Calendar.HOUR_OF_DAY, t.first); c.set(Calendar.MINUTE, t.second); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis <= now + 20_000L) c.add(Calendar.DAY_OF_YEAR, 1)
        val at = c.timeInMillis
        val rep = Notes.repOf(q)
        if (rep == 2 || rep == 3) {
            // 평일·주말 알람은 해당하는 첫날로 맞춘다
            val d = c.get(Calendar.DAY_OF_WEEK)
            val weekend = d == Calendar.SATURDAY || d == Calendar.SUNDAY
            if ((rep == 2 && weekend) || (rep == 3 && !weekend)) c.timeInMillis = Notes.nextAt(c.timeInMillis, rep)
        }
        val at2 = c.timeInMillis
        val same = Notes.reminders(ctx).firstOrNull { it.ring && it.at == at2 }
        if (same != null) {
            // 시계 앱 등록이 지난번에 안 됐을 수 있으므로, 다시 말하면 등록 요청을 한 번 더 보낸다 (루나의 예비 알람은 그대로)
            // 되풀이 조건이 다르면 조용히 바꾸지 않는다
            // 그 알람 하나만 지우는 말을 알려 준다 ("다 지워 줘"를 권하면 다른 알람까지 지워진다)
            if (same.rep != rep) return "같은 시각에 " + Notes.repWord(same.rep).trim().ifBlank { "한 번 울리는" } + " 알람이 이미 있어요. 바꾸려면 먼저, " + alarmName(same) + " 지워 줘, 라고 한 뒤 다시 맞춰 주세요." +
                (if (same.clock) " 시계 앱에 등록된 것도 확인해 주세요." else "")
            if (clockOk(ctx) && same.clock) { toClock(ctx, same, same.rep); return Fmt.when_(at2, false) + " 알람을 시계 앱에 다시 등록할게요." }
            return Fmt.when_(at2, false) + " 알람은 이미 맞춰져 있어요."
        }
        val r = Notes.addReminder(ctx, at2, Notes.repWord(rep) + "알람", true, rep)
        val left = (at2 - now) / 60_000L * 60_000L
        val h12 = (if (t.first < 12) "오전 " else "오후 ") + (if (t.first % 12 == 0) 12 else t.first % 12) + "시" + (if (t.second > 0) " ${t.second}분" else "")
        // 시계 앱은 '다음에 오는 그 시각'으로만 등록되므로 24시간 안쪽(또는 되풀이)일 때만 맡긴다
        if (clockOk(ctx) && (rep > 0 || at2 - now < 23 * 3600_000L + 50 * 60_000L)) {
            toClock(ctx, r, rep)
            return if (rep > 0) Notes.repWord(rep) + h12 + " 알람을 시계 앱에 등록할게요."
            else Fmt.when_(at2, false) + " 알람을 시계 앱에 등록할게요." + (if (left >= 60_000L) " " + spanText(left) + " 뒤에 울려요." else "")
        }
        return if (rep > 0) Notes.repWord(rep) + h12 + "에 알람이 울리게 맞췄어요. 첫 알람은 " + Fmt.when_(at2, false) + "."
        else Fmt.when_(at2, false) + "에 알람을 맞췄어요." + (if (left >= 60_000L) " " + spanText(left) + " 뒤에 울려요." else "")
    }

    /** 시계 앱에 등록할 수 있는 상황인지. 잠겨 있으면 시계 앱이 등록을 안 받아서 루나가 직접 울린다. */
    private fun clockOk(ctx: Context): Boolean {
        if (!Prefs(ctx).clockAlarm || noClock) return false
        return try { !(ctx.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager).isKeyguardLocked } catch (e: Exception) { false }
    }

    const val CLOCK_PKG = "com.sec.android.app.clockpackage"

    /** 알람을 시계 앱에 등록하는 화면을 연다. 루나의 알람 r은 예비로 남겨 두고, 울릴 때 시계 앱에 등록됐는지 보고 빠진다. */
    private fun toClock(ctx: Context, r: Notes.Remind, rep: Int) {
        val c = Calendar.getInstance()
        c.timeInMillis = r.at
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
        i.putExtra(AlarmClock.EXTRA_HOUR, c.get(Calendar.HOUR_OF_DAY))
        i.putExtra(AlarmClock.EXTRA_MINUTES, c.get(Calendar.MINUTE))
        i.putExtra(AlarmClock.EXTRA_MESSAGE, "루나")
        i.putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        val days = when (rep) {
            1 -> arrayListOf(Calendar.SUNDAY, Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY)
            2 -> arrayListOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY)
            3 -> arrayListOf(Calendar.SATURDAY, Calendar.SUNDAY)
            else -> null
        }
        if (days != null) i.putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, days)
        val hasClock = try { ctx.packageManager.getPackageInfo(CLOCK_PKG, 0); true } catch (e: Exception) { false }
        if (hasClock) i.setPackage(CLOCK_PKG)
        launch = i
        Notes.markClock(ctx, r.id)
    }

    fun setTimer(ctx: Context, q: String): String {
        val ms = durationMs(q) ?: return "몇 분으로 맞출지 못 알아들었어요. 예를 들어, 10분 타이머 맞춰 줘, 라고 말해 주세요."
        if (ms > 86_400_000L) return "타이머는 24시간까지만 맞출 수 있어요."
        if (ms < 5_000L) return "타이머는 5초부터 맞출 수 있어요."
        Notes.addReminder(ctx, System.currentTimeMillis() + ms, spanText(ms) + " 타이머", true)
        return spanText(ms) + " 타이머를 맞췄어요."
    }

    /** 루나가 맞춘 알람(또는 타이머)을 끄고 지운다. */
    /** "매일 오전 7시 알람"처럼 알람 하나를 가리키는 말 */
    fun alarmName(r: Notes.Remind): String {
        if (r.text.contains("타이머")) return r.text
        val c = Calendar.getInstance(); c.timeInMillis = r.at
        val h = c.get(Calendar.HOUR_OF_DAY); val m = c.get(Calendar.MINUTE)
        return Notes.repWord(r.rep) + (if (h < 12) "오전 " else "오후 ") + (if (h % 12 == 0) 12 else h % 12) + "시" + (if (m > 0) " ${m}분" else "") + " 알람"
    }

    /** "응"이라고 하면 지울 것들 (여러 개를 한꺼번에 지울 때는 먼저 물어본다) */
    class PendingDelete(val ids: List<Long>, val time: Long, val clock: Boolean)
    @Volatile var pendingDelete: PendingDelete? = null
    private val deleteLock = Any()

    /** 대화가 끝나거나 새로 시작되면 물어 둔 삭제는 버린다. 다음 대화의 "응"이 지난 질문에 붙지 않게 한다. */
    fun dropDelete() { synchronized(deleteLock) { pendingDelete = null } }

    /**
     * 삭제 확인에 대한 답을 처리한다. p는 호출한 쪽이 방금 확인한 바로 그 질문이어야 하고, 한 번만 쓰인다.
     * 그사이 버려졌거나 다른 질문으로 바뀌었거나 60초가 지났으면 아무것도 지우지 않는다.
     */
    fun confirmDelete(ctx: Context, p: PendingDelete, yes: Boolean): String {
        synchronized(deleteLock) {
            if (pendingDelete !== p) return "지울 것이 없어요."
            pendingDelete = null
        }
        if (!yes) return "알겠어요. 지우지 않았어요."
        if (System.currentTimeMillis() - p.time >= 60_000L) return "시간이 지나서 지우지 않았어요. 다시 말해 주세요."
        if (!beginSave()) return "취소했어요."
        var n = 0
        val live = Notes.reminders(ctx).map { it.id }.toSet()
        for (id in p.ids) if (live.contains(id)) { Notes.removeReminder(ctx, id); n++ }
        if (p.clock) launch = Intent(AlarmClock.ACTION_SHOW_ALARMS)
        return "${n}개를 지웠어요." + (if (p.clock) " 시계 앱에 등록된 것은 지금 여는 화면에서 꺼 주세요." else "")
    }

    /**
     * 루나가 맞춘 알람(또는 타이머)을 끄고 지운다.
     * 말한 시각·되풀이 조건으로 대상을 좁히고, 하나로 정해지지 않으면 아무것도 지우지 않는다.
     * 여러 개를 지우는 것은 "다", "전부"라고 분명히 말했을 때만, 개수를 말하고 확인받은 뒤에 한다.
     */
    fun cancelAlarms(ctx: Context, timer: Boolean, q0: String = ""): String {
        val q = normTime(q0)
        val stopped = Notifier.stopRinging(ctx)
        if (stopped > 0) return "껐어요."        // 울리는 것을 끄는 것과 맞춰 둔 것을 지우는 것은 다르다
        pendingDelete = null
        val name = if (timer) "타이머" else "알람"
        val every = Notes.reminders(ctx).filter { it.ring && it.text.contains("타이머") == timer }
        if (every.isEmpty()) {
            launch = Intent(if (timer) AlarmClock.ACTION_SHOW_TIMERS else AlarmClock.ACTION_SHOW_ALARMS)
            return "제가 맞춘 ${name}은 없어요. 시계 앱에서 맞춘 것은 시계 앱에서만 끌 수 있어서 그 화면을 열게요."
        }
        val all = Regex("(?<!마)다( |$)|전부|모두|모든|싹|전체").containsMatchIn(q)
        var sel = every
        var narrowed = false
        if (!timer) {
            // 시각으로 좁힌다. 오전·오후를 말하지 않았으면 둘 다 본다.
            val tm = Regex("(오전|오후|아침|새벽|낮|저녁|밤)? ?$N ?시(?!간) ?(?:([0-9]+|[가-힣]{1,3}) ?분|(반))?").findAll(q).firstOrNull { n(it.groupValues[2]) != null }
            if (tm != null) {
                val h0 = n(tm.groupValues[2]) ?: -1
                val min = if (tm.groupValues[4] == "반") 30 else (if (tm.groupValues[3].isNotBlank()) n(tm.groupValues[3]) ?: 0 else 0)
                val ap = tm.groupValues[1]
                val hours: Set<Int> = when {
                    h0 !in 0..24 -> emptySet()
                    h0 > 12 -> setOf(h0 % 24)
                    h0 == 0 -> setOf(0)          // "0시"는 자정만
                    ap == "오전" || ap == "아침" || ap == "새벽" -> setOf(h0 % 12)
                    ap == "오후" || ap == "저녁" || ap == "낮" -> setOf(h0 % 12 + 12)
                    ap == "밤" -> setOf(if (h0 % 12 in 0..4) h0 % 12 else h0 % 12 + 12)
                    else -> setOf(h0 % 12, h0 % 12 + 12)
                }
                sel = sel.filter { r -> val c = Calendar.getInstance(); c.timeInMillis = r.at; hours.contains(c.get(Calendar.HOUR_OF_DAY)) && c.get(Calendar.MINUTE) == min }
                narrowed = true
            } else if (Regex("[0-9] ?시(?!간)|[0-9]:[0-9]").containsMatchIn(q)) {
                // 시각을 말한 것 같은데 알아듣지 못했으면 엉뚱한 것을 지우지 않고 되묻는다
                return "어느 시각인지 못 알아들었어요. 예를 들어, 7시 30분 알람 지워 줘, 라고 말해 주세요."
            }
            // 되풀이 조건으로 좁힌다. 지울 때는 "주말 알람"도 주말마다 울리는 알람으로 본다.
            val rep = Notes.repOf(q).let { if (it == 0 && q.contains("주말")) 3 else it }
            if (rep > 0) { sel = sel.filter { it.rep == rep }; narrowed = true }
            else if (Regex("되풀이|반복").containsMatchIn(q)) { sel = sel.filter { it.rep > 0 }; narrowed = true }
        }
        if (timer) {
            // 타이머는 길이로 좁힌다 ("3분 타이머 꺼 줘")
            val d = durationMs(q)
            if (d != null) { sel = sel.filter { it.text.startsWith(spanText(d) + " ") }; narrowed = true }
        }
        fun list(l: List<Notes.Remind>) = l.take(5).joinToString(", ") { alarmName(it) } + (if (l.size > 5) " 등" else "")
        if (sel.isEmpty()) return "그런 ${name}은 없어요. 지금 있는 것은 " + list(every) + "이에요."
        if (sel.size == 1 && (narrowed || every.size == 1)) {
            val r = sel[0]
            if (!beginSave()) return "취소했어요."
            Notes.removeReminder(ctx, r.id)
            if (r.clock) launch = Intent(AlarmClock.ACTION_SHOW_ALARMS)
            return alarmName(r) + (if (timer) "를" else "을") + " 지웠어요." + (if (r.clock) " 시계 앱에 등록된 것은 지금 여는 화면에서 꺼 주세요." else "") +
                (if (every.size > 1) " 다른 $name ${every.size - 1}개는 그대로예요." else "")
        }
        if (all) {
            // 여러 개: 개수를 말하고 확인받는다
            pendingDelete = PendingDelete(sel.map { it.id }, System.currentTimeMillis(), sel.any { it.clock })
            return (if (narrowed) list(sel) + ", " else "") + "$name ${sel.size}개를 모두 지울까요?"
        }
        // 하나로 정해지지 않으면 지우지 않는다
        return "$name${if (timer) "가" else "이"} ${sel.size}개 있어요. " + list(sel) + "이에요. 어떤 것을 지울지 " + (if (timer) "말해 주세요." else "시각을 넣어서 말해 주세요. 예를 들어, 7시 알람 지워 줘.") + " 전부 지우려면, $name 다 지워 줘, 라고 하세요."
    }

    /** 루나 타이머가 얼마나 남았는지 */
    fun timerText(ctx: Context): String {
        val now = System.currentTimeMillis()
        val ts = Notes.reminders(ctx).filter { it.ring && it.text.contains("타이머") && it.at > now }
        if (ts.isEmpty()) return "지금 돌아가는 타이머가 없어요."
        return ts.joinToString(" ") { val left = it.at - now; "타이머가 " + (if (left < 60_000L) "${left / 1000L}초" else spanText(left / 1000L * 1000L)) + " 남았어요." }
    }

    fun spanText(ms: Long): String {
        val s = ms / 1000L
        val sb = StringBuilder()
        if (s >= 3600) sb.append(s / 3600).append("시간 ")
        if (s % 3600 >= 60) sb.append(s % 3600 / 60).append("분 ")
        if (s % 60 > 0) sb.append(s % 60).append("초")
        return sb.toString().trim()
    }

    // ---------- 음악 · 소리 ----------

    private fun mediaKey(ctx: Context, code: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    fun playMusic(ctx: Context, what: String): String {
        if (what.isBlank()) {
            closeAfter = true
            return try { mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PLAY); "재생할게요." } catch (e: Exception) { "재생하지 못했어요." }
        }
        val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
        i.putExtra(SearchManager.QUERY, what)
        // 음악 앱이 이 요청을 못 받으면 유튜브 검색으로 연다
        i.putExtra("luna_fallback", "https://www.youtube.com/results?search_query=" + Uri.encode(what))
        i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
        val yt = "com.google.android.apps.youtube.music"
        val installed = try { ctx.packageManager.getPackageInfo(yt, 0); true } catch (e: Exception) { false }
        if (installed) i.setPackage(yt)
        launch = i
        return "$what, 틀어 드릴게요."
    }

    fun mediaControl(ctx: Context, kind: String): String {
        closeAfter = true
        return try {
            when (kind) {
                "next" -> { mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_NEXT); "다음 곡으로 넘겼어요." }
                "prev" -> { mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS); "이전 곡으로 돌아갔어요." }
                "pause" -> { mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE); "멈췄어요." }
                else -> { mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PLAY); "다시 재생할게요." }
            }
        } catch (e: Exception) { "음악을 조작하지 못했어요." }
    }

    fun volume(ctx: Context, up: Boolean): String {
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            for (k in 0..1) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            if (up) "소리를 키웠어요." else "소리를 줄였어요."
        } catch (e: Exception) { "소리를 바꾸지 못했어요." }
    }

    fun torch(ctx: Context, on: Boolean): String {
        return try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
                ?: return "이 휴대폰에서 손전등을 찾지 못했어요."
            cm.setTorchMode(id, on)
            torchOn = on
            if (on) "손전등을 켰어요." else "손전등을 껐어요."
        } catch (e: Exception) { if (on) "손전등을 켜지 못했어요." else "손전등을 끄지 못했어요." }
    }

    // ---------- 길 안내 · 앱 열기 ----------

    fun navigate(ctx: Context, dest0: String): String {
        if (dest0.isBlank()) return "어디로 안내할지 못 알아들었어요."
        // "집", "회사"는 설정에 적어 둔 주소로 바꾼다
        var dest = dest0.trim()
        var label = ""
        val d0 = dest.replace(Regex("^우리 ?"), "").replace(" ", "")
        if (d0 == "집" || d0 == "회사" || d0 == "사무실" || d0 == "직장") {
            val home = d0 == "집"
            val saved = if (home) Prefs(ctx).homeAddr else Prefs(ctx).workAddr
            if (saved.isBlank()) return (if (home) "집" else "회사") + " 주소를 아직 몰라요. 루나 앱 설정의 집, 회사 주소 칸에 적어 주시면 다음부터 바로 안내할게요."
            label = if (home) "집" else "회사"
            dest = saved
        }
        val tmap = try { ctx.packageManager.getPackageInfo("com.skt.tmap.ku", 0); true } catch (e: Exception) { false }
        val geo = "geo:0,0?q=" + Uri.encode(dest)
        // 목적지 좌표를 먼저 찾는다. 찾으면 목록에서 고를 필요 없이 바로 안내가 시작된다.
        var lat = 0.0; var lon = 0.0; var addr = ""
        // '집', '회사'처럼 사람마다 다른 곳은 좌표를 추측하지 않고 티맵 검색에 맡긴다
        val vague = dest.replace(" ", "").length < 2 || Regex("^(우리 ?)?(집|회사|학교|사무실|본가|직장)$").matches(dest.trim())
        if (!vague) try {
            @Suppress("DEPRECATION")
            val a = android.location.Geocoder(ctx, java.util.Locale.KOREA).getFromLocationName(dest, 1, 33.0, 124.0, 39.5, 132.0)?.firstOrNull()
            // 주소나 이름이 분명하게 맞는 곳일 때만 바로 안내한다. 애매하면(체인점, 동네 이름) 티맵 검색에 맡긴다.
            val precise = a != null && (a.thoroughfare != null || a.subThoroughfare != null ||
                (a.featureName ?: "").replace(" ", "").contains(dest.replace(" ", "")))
            if (a != null && precise && a.hasLatitude() && a.hasLongitude()) {
                lat = a.latitude; lon = a.longitude
                addr = (a.getAddressLine(0) ?: "").replace("대한민국 ", "").trim()
            }
        } catch (e: Throwable) { }
        val found = lat != 0.0 && lon != 0.0
        val i = when {
            tmap && found -> Intent(Intent.ACTION_VIEW, Uri.parse("tmap://route?goalname=" + Uri.encode(dest) + "&goalx=$lon&goaly=$lat")).setPackage("com.skt.tmap.ku")
            tmap -> Intent(Intent.ACTION_VIEW, Uri.parse("tmap://search?name=" + Uri.encode(dest))).setPackage("com.skt.tmap.ku")
            found -> Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$lat,$lon"))
            else -> Intent(Intent.ACTION_VIEW, Uri.parse(geo))
        }
        i.putExtra("luna_fallback", geo)   // 못 열면 지도 앱으로 연다
        launch = i
        return when {
            found && label.isNotBlank() -> "$label, 으로 길 안내를 시작할게요."
            found -> dest + (if (addr.isNotBlank()) ", $addr" else "") + ", 으로 길 안내를 시작할게요. 다른 곳이면 티맵에서 바꿔 주세요."
            tmap -> (label.ifBlank { dest }) + ", 위치를 정확히 찾지 못해서 티맵 검색 화면을 열게요. 목적지를 눌러 주세요."
            else -> "$dest, 지도를 열게요."
        }
    }

    private val appAlias = mapOf("카톡" to "카카오톡", "유튜브 뮤직" to "YouTube Music", "유튭" to "YouTube", "유튜브" to "YouTube", "인스타" to "Instagram",
        "인스타그램" to "Instagram", "크롬" to "Chrome", "지메일" to "Gmail", "구글 지도" to "지도", "넷플릭스" to "Netflix", "페북" to "Facebook",
        "페이스북" to "Facebook", "티맵" to "TMAP", "t맵" to "TMAP", "티 맵" to "TMAP", "플레이 스토어" to "Play 스토어", "플레이스토어" to "Play 스토어", "계산기" to "계산기", "사진" to "갤러리")

    /** 앱 이름으로 앱을 연다. 맞는 앱이 없으면 null (다른 뜻일 수 있으므로). */
    fun openApp(ctx: Context, spoken: String): String? {
        val want = spoken.trim()
        if (want.length < 2) return null
        val pm = try { ctx.packageManager } catch (e: Exception) { null } ?: return null
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = try { pm.queryIntentActivities(main, 0) } catch (e: Exception) { return null }
        fun norm(s: String) = s.lowercase().replace(" ", "")
        val alias = appAlias.entries.firstOrNull { norm(it.key) == norm(want) }?.value
        val keys = listOf(want, alias ?: want).map { norm(it) }.distinct()
        var best: android.content.pm.ResolveInfo? = null
        var bestLabel = ""
        for (ri in apps) {
            val label = try { ri.loadLabel(pm).toString() } catch (e: Exception) { continue }
            val l = norm(label)
            if (keys.any { it == l }) { best = ri; bestLabel = label; break }
            if (best == null && keys.any { l.contains(it) || (l.length >= 3 && it.contains(l)) }) { best = ri; bestLabel = label }
        }
        val b = best ?: return null
        if (b.activityInfo.packageName == ctx.packageName) return null
        val i = pm.getLaunchIntentForPackage(b.activityInfo.packageName) ?: return null
        launch = i
        return "$bestLabel, 열게요."
    }

    // ---------- 전화 · 문자 ----------
    // 전화를 직접 걸거나 문자를 직접 보내는 권한은 쓰지 않는다 (휴대폰 보안이 피싱 앱으로 보고 설치를 막는다).
    // 대신 번호와 내용을 채운 화면을 열어 주고, 마지막 버튼은 사용자가 누른다.

    /** 사람의 전화번호를 찾는다. 루나에 등록한 번호가 먼저, 없으면 휴대폰 연락처에서 찾는다. */
    fun phoneOf(ctx: Context, spoken: String): Prefs.Room? {
        val pr = Prefs(ctx)
        val reg = pr.roomsSpoken(spoken).filter { it.phone.isNotBlank() }.maxByOrNull { it.key.length }
        if (reg != null) return reg
        // 등록한 방의 실제 이름(예: 부르는 이름 '윤지' → '김윤지')으로도 찾아 본다
        val names = (listOf(spoken) + pr.roomsSpoken(spoken).map { it.key }).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        for (n in names) { val c = fromContacts(ctx, n); if (c != null) return c }
        return null
    }

    fun contactsOk(ctx: Context) = has(ctx, android.Manifest.permission.READ_CONTACTS)

    private fun fromContacts(ctx: Context, name: String): Prefs.Room? {
        if (!contactsOk(ctx)) return null
        val want = name.replace(" ", "")
        if (want.isEmpty()) return null
        class Hit(val name: String, val number: String, val score: Int)
        val hits = ArrayList<Hit>()
        try {
            ctx.contentResolver.query(CPhone.CONTENT_URI, arrayOf(CPhone.DISPLAY_NAME, CPhone.NUMBER, CPhone.TYPE, CPhone.STARRED),
                null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val dn = c.getString(0) ?: continue
                    val num = (c.getString(1) ?: "").replace(Regex("[^0-9+]"), "")
                    if (num.length < 3) continue
                    val d = dn.replace(" ", "")
                    // 음성 인식이 한 글자를 비슷한 소리로 잘못 듣는 일이 많다 (동상 → 동생).
                    // 그래서 이름 전체가 소리로 거의 같은 사람을, 이름 일부만 겹치는 사람보다 먼저 고른다.
                    if (want.length == 1 && d != want) continue          // 한 글자 이름(형, 딸)은 똑같을 때만
                    val near = if (d.length == want.length && d.length >= 2) jamoDistance(d, want) else 99
                    val extra = d.length - want.length
                    var sc = when {
                        d == want -> 200
                        extra in 1..2 && (d.endsWith(want) || d.startsWith(want)) -> 120   // 김+민수, 아빠+폰
                        near <= 1 && want.length >= 3 -> 88
                        d.endsWith(want) || d.startsWith(want) -> 70
                        near <= 1 -> 60                                                   // 두 글자 이름은 한 자모 차이가 흔해서 낮게 본다
                        d.contains(want) -> 50
                        near <= 2 && want.length >= 3 -> 45
                        else -> 0
                    }
                    if (sc == 0) continue
                    sc -= minOf(20, d.length - want.length)      // 이름이 짧을수록(군더더기가 적을수록) 우선
                    if (c.getInt(2) == CPhone.TYPE_MOBILE) sc += 5
                    if (c.getInt(3) == 1) sc += 8                  // 즐겨찾기
                    hits.add(Hit(dn, num, sc))
                }
            }
        } catch (e: Exception) { return null }
        val best = hits.maxByOrNull { it.score } ?: return null
        return Prefs.Room(best.name, "", "auto", false, best.number)
    }

    /** 한글을 자모로 풀어서 두 이름이 소리로 얼마나 다른지 센다. */
    private fun jamo(s: String): String {
        val sb = StringBuilder()
        for (ch in s) {
            val k = ch.code - 0xAC00
            if (k in 0..11171) { sb.append((0x1100 + k / 588).toChar()).append((0x1161 + (k % 588) / 28).toChar()); if (k % 28 != 0) sb.append((0x11A7 + k % 28).toChar()) }
            else sb.append(ch.lowercaseChar())
        }
        return sb.toString()
    }

    fun jamoDistance(a0: String, b0: String): Int {
        val a = jamo(a0); val b = jamo(b0)
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    private fun noNumber(ctx: Context, name: String) =
        if (contactsOk(ctx)) "${name}의 전화번호를 연락처에서 찾지 못했어요. 연락처에 저장된 이름으로 다시 말해 주세요."
        else "${name}의 전화번호를 찾으려면 연락처 권한이 필요해요. 루나 앱 첫 화면에서 권한 허용하기를 눌러 주세요."

    fun noNumberMsg(ctx: Context, name: String) = noNumber(ctx, name)

    fun call(ctx: Context, who: String): String {
        val name = who.trim()
        if (name.isBlank()) return "누구에게 걸지 못 알아들었어요."
        val digits = name.replace(Regex("[^0-9]"), "")
        val number: String
        val label: String
        if (digits.length >= 7 && digits.length >= name.replace(" ", "").replace("-", "").length - 1) {
            number = digits; label = digits.toCharArray().joinToString(" ")
        } else {
            // "동생이한테"처럼 이름 뒤에 '이'가 붙어 들린 경우도 찾아 본다
            val r = phoneOf(ctx, name) ?: (if (name.length >= 3 && name.endsWith("이")) phoneOf(ctx, name.dropLast(1)) else null) ?: return noNumber(ctx, name)
            number = r.phone; label = r.key
        }
        launch = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)))
        return "${label}에게 전화 화면을 열게요. 통화 버튼만 눌러 주세요."
    }

    /** 받는 사람과 내용을 채운 문자 화면을 여는 인텐트 */
    fun smsIntent(number: String, text: String): Intent {
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)))
        i.putExtra("sms_body", text)
        return i
    }

    /** 내용을 담아 카카오톡의 '보낼 곳 고르기' 화면을 여는 인텐트 */
    fun kakaoIntent(text: String): Intent {
        val i = Intent(Intent.ACTION_SEND)
        i.type = "text/plain"
        i.putExtra(Intent.EXTRA_TEXT, text)
        i.setPackage("com.kakao.talk")
        return i
    }

    // ---------- 집 컴퓨터 켜기 ----------

    /** 같은 와이파이(공유기)에 있는 컴퓨터를 켜는 신호를 보낸다. */
    fun wakePc(ctx: Context): String {
        val mac = Prefs(ctx).pcMac.replace(Regex("[^0-9A-Fa-f]"), "")
        if (mac.length != 12) return "컴퓨터 주소가 아직 없어요. 루나 설정의 집 컴퓨터 칸에 주소를 넣어 주세요."
        return try {
            val b = ByteArray(6) { mac.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            val data = ByteArray(102)
            for (k in 0 until 6) data[k] = 0xFF.toByte()
            for (k in 1..16) System.arraycopy(b, 0, data, k * 6, 6)
            var sentAny = false
            // 와이파이 쪽으로 확실히 나가도록, 와이파이 망에 묶어서 그 망의 방송 주소로 보낸다
            try {
                val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                for (net in cm.allNetworks) {
                    val caps = cm.getNetworkCapabilities(net) ?: continue
                    if (!caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) continue
                    val lp = cm.getLinkProperties(net) ?: continue
                    for (la in lp.linkAddresses) {
                        val ad = la.address as? java.net.Inet4Address ?: continue
                        val ip = ad.address
                        val prefix = la.prefixLength
                        val bc = ByteArray(4)
                        for (k in 0 until 4) {
                            val bits = (prefix - k * 8).coerceIn(0, 8)
                            val mask = (0xFF shl (8 - bits)) and 0xFF
                            bc[k] = ((ip[k].toInt() and mask) or (mask.inv() and 0xFF)).toByte()
                        }
                        DatagramSocket().use { s ->
                            net.bindSocket(s)
                            s.broadcast = true
                            for (port in intArrayOf(9, 7)) for (r in 0..2) {
                                s.send(DatagramPacket(data, data.size, InetAddress.getByAddress(bc), port))
                                sentAny = true
                                try { s.send(DatagramPacket(data, data.size, InetAddress.getByName("255.255.255.255"), port)) } catch (x: Exception) { }
                            }
                        }
                        sentAny = true
                    }
                }
            } catch (e: Exception) { }
            if (!sentAny) return "지금 와이파이에 연결돼 있지 않아요. 집 와이파이에 연결된 뒤에 다시 말해 주세요."
            "컴퓨터 켜는 신호를 보냈어요. 집 와이파이에 연결돼 있을 때만 켜져요."
        } catch (e: Exception) { "신호를 보내지 못했어요. 집 와이파이에 연결돼 있는지 확인해 주세요." }
    }

    // ---------- 상태 확인 ("알람 켜졌어?", "지금 무음이야?") ----------

    @Volatile var torchOn = false
        private set

    private fun ask(q: String) = Regex("켜졌|켜져|켜 ?있|꺼졌|꺼져|맞춰졌|맞춰져|맞췄|맞춰 ?놨|해 ?놨|해놓|돼 ?있|되어 ?있|됐어|됐나|됐니|있어|있나|있니|있지|인가|이야|야\\?|언제|몇|얼마|어때|상태|확인|맞아|울려\\?|울리나|연결").containsMatchIn(q)

    private fun command(q: String) = Regex("(맞춰|켜|꺼|(?<!확인)(?<!말)(?<!얘기)해|바꿔|설정해|틀어|올려|내려|키워|줄여) ?(줘|주세요|봐|라)").containsMatchIn(q)

    fun nextAlarmText(ctx: Context): String {
        return try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
            val info = am.nextAlarmClock ?: return "지금 맞춰진 알람이 없어요."
            val left = info.triggerTime - System.currentTimeMillis()
            "네, 다음 알람은 " + Fmt.when_(info.triggerTime, false) + "에 울려요." + (if (left in 60_000L..24 * 3600_000L) " " + spanText(left / 60_000L * 60_000L) + " 남았어요." else "")
        } catch (e: Exception) { "알람을 확인하지 못했어요." }
    }

    private fun soundModeText(ctx: Context): String {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val mode = when (am.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "무음"
            AudioManager.RINGER_MODE_VIBRATE -> "진동"
            else -> "소리"
        }
        var dnd = ""
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (nm.currentInterruptionFilter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL) dnd = " 방해 금지 모드도 켜져 있어요."
        } catch (e: Exception) { }
        return "지금은 $mode 모드예요.$dnd"
    }

    private fun volumeText(ctx: Context): String {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        fun pct(stream: Int): Int { val mx = am.getStreamMaxVolume(stream); return if (mx <= 0) 0 else am.getStreamVolume(stream) * 100 / mx }
        return "음악 소리는 ${pct(AudioManager.STREAM_MUSIC)}퍼센트, 벨소리는 ${pct(AudioManager.STREAM_RING)}퍼센트, 알람 소리는 ${pct(AudioManager.STREAM_ALARM)}퍼센트예요."
    }

    private fun netText(ctx: Context): String {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "지금은 인터넷에 연결돼 있지 않아요."
            when {
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "와이파이에 연결돼 있어요."
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "와이파이는 연결돼 있지 않고, 데이터로 인터넷을 쓰고 있어요."
                else -> "인터넷에 연결돼 있어요."
            }
        } catch (e: Exception) { "연결 상태를 확인하지 못했어요." }
    }

    private fun audioOutText(ctx: Context): String {
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val bt = devs.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            val wired = devs.any { it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET }
            when {
                bt != null -> "네, 블루투스 기기 " + (bt.productName?.toString() ?: "") + " 가 연결돼 있어요."
                wired -> "유선 이어폰이 연결돼 있어요."
                else -> "연결된 이어폰이나 블루투스 스피커가 없어요."
            }
        } catch (e: Exception) { "연결 상태를 확인하지 못했어요." }
    }

    private fun lunaText(ctx: Context): String {
        val pr = Prefs(ctx)
        val listen = (android.provider.Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: "").contains(ctx.packageName)
        fun onOff(b: Boolean) = if (b) "켜져 있고" else "꺼져 있고"
        return "알림 읽기는 " + onOff(listen) + ", 일정 자동 감지는 " + onOff(pr.detectOn) + ", 아침 브리핑은 " + (if (pr.morningOn) pr.morningTime + "에" else "꺼져 있고") +
            ", 저녁 브리핑은 " + (if (pr.eveningOn) pr.eveningTime + "에 맞춰져 있어요." else "꺼져 있어요.")
    }

    /** 무언가의 상태를 물어보는 말이면 대답을, 아니면 null을 돌려준다. */
    fun status(ctx: Context, q: String): String? {
        if (!ask(q) || command(q)) return null
        return try {
            when {
                Regex("타이머").containsMatchIn(q) -> timerText(ctx)
                Regex("알람|모닝콜").containsMatchIn(q) -> nextAlarmText(ctx)
                Regex("(예약|맞춰).{0,6}알림|알림.{0,6}(예약|맞춰|있어|남)|리마인더").containsMatchIn(q) -> {
                    val now = System.currentTimeMillis()
                    val l = Notes.reminders(ctx).filter { it.at > now }
                    if (l.isEmpty()) "예약해 둔 알림이 없어요." else "예약한 알림은 ${l.size}개예요. " + l.take(5).joinToString(". ") { Fmt.when_(it.at, false) + ", " + it.text } + "."
                }
                Regex("(무음|진동|매너 ?모드|소리 ?모드|방해 ?금지).{0,8}(이야|인가|야|맞아|상태|확인|켜졌|켜져|돼|됐|되어|있)").containsMatchIn(q) -> soundModeText(ctx)
                Regex("(볼륨|음량|소리).{0,6}(몇|얼마|어느|어때|상태|확인)").containsMatchIn(q) -> volumeText(ctx)
                Regex("(와이파이|wifi|WiFi|Wi-Fi|인터넷|데이터).{0,8}(연결|켜졌|켜져|돼|됐|되|잡혀|상태|확인)").containsMatchIn(q) -> netText(ctx)
                Regex("(블루투스|이어폰|버즈|헤드폰|헤드셋|스피커).{0,8}(연결|켜졌|켜져|돼|됐|되|붙|상태|확인)").containsMatchIn(q) -> audioOutText(ctx)
                Regex("(노래|음악).{0,8}(나오|재생|틀어져|켜져|켜졌)").containsMatchIn(q) -> {
                    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    if (am.isMusicActive) "네, 지금 소리가 재생되고 있어요." else "지금은 재생 중인 음악이 없어요."
                }
                Regex("손전등|플래시|후레쉬|후레시").containsMatchIn(q) -> if (torchOn) "네, 제가 켠 손전등이 켜져 있어요." else "제가 켠 손전등은 없어요."
                Regex("충전.{0,4}(되고|돼|중|하고|됐|되는)").containsMatchIn(q) -> {
                    val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
                    val lv = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    if (bm.isCharging) "네, 충전 중이고 지금 ${lv}퍼센트예요." else "충전 중이 아니에요. 배터리는 ${lv}퍼센트예요."
                }
                Regex("알림 ?읽기|일정 ?감지|자동 ?감지|브리핑.{0,6}(켜|몇 ?시|언제|맞춰)|루나.{0,6}(상태|설정)").containsMatchIn(q) -> lunaText(ctx)
                else -> null
            }
        } catch (e: Exception) { null }
    }

    /** "무음으로 해 줘", "진동으로 바꿔 줘", "소리 모드로 해 줘" */
    fun setSoundMode(ctx: Context, q: String): String? {
        val mode = when {
            Regex("무음").containsMatchIn(q) -> AudioManager.RINGER_MODE_SILENT
            Regex("진동|매너 ?모드").containsMatchIn(q) -> AudioManager.RINGER_MODE_VIBRATE
            Regex("소리 ?모드|벨소리").containsMatchIn(q) -> AudioManager.RINGER_MODE_NORMAL
            else -> return null
        }
        if (!Regex("(으로|로|모드) ?(좀 )?(해|바꿔|전환|설정|돌려)|(해제|풀어|꺼) ?(줘|주세요)").containsMatchIn(q)) return null
        val target = if (Regex("해제|풀어|꺼 ?(줘|주세요)").containsMatchIn(q)) AudioManager.RINGER_MODE_NORMAL else mode
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.ringerMode = target
            when (target) {
                AudioManager.RINGER_MODE_SILENT -> "무음으로 바꿨어요."
                AudioManager.RINGER_MODE_VIBRATE -> "진동으로 바꿨어요."
                else -> "소리 모드로 바꿨어요."
            }
        } catch (e: Exception) {
            "소리 모드를 바꾸지 못했어요. 휴대폰 설정에서 루나에게 방해 금지 권한을 허용해야 해요."
        }
    }

    /** 직접 켤 수 없는 것은 설정 화면을 열어 준다. */
    fun openPanel(q: String): String? {
        if (!Regex("(켜|꺼|연결해|설정) ?(줘|주세요)").containsMatchIn(q)) return null
        return when {
            Regex("와이파이|wifi|WiFi").containsMatchIn(q) -> { launch = Intent(android.provider.Settings.Panel.ACTION_WIFI); "와이파이는 제가 직접 켜고 끌 수 없어서, 바로 누를 수 있게 화면을 열게요." }
            Regex("블루투스").containsMatchIn(q) -> { launch = Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS); "블루투스는 제가 직접 켜고 끌 수 없어서, 설정 화면을 열게요." }
            else -> null
        }
    }
}
