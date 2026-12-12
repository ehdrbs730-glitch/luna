package com.luna.app

import android.content.Context
import android.os.BatteryManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Brain {
    private const val SYS = """너는 '%NAME%'라는 이름의 개인 음성 비서다. 사용자의 휴대폰 안에서 동작한다.
- 한국어 존댓말로, 말하듯이 짧게 1~3문장으로 대답한다.
- 목소리로 읽히므로 마크다운, 기호, 이모지, 목록을 쓰지 않는다.
- 시간과 숫자는 읽기 쉽게 말한다. 예: 오후 7시, 3도.
- 아래 [참고 정보]가 주어지면 그 안에서만 사실을 말하고, 없는 내용은 지어내지 않는다.
- 사용자가 물어본 것에만 답한다. 날씨를 물으면 물어본 부분(우산, 옷, 기온 등)을 먼저 답한다.
- 메시지에서 보낸 사람이 '나'인 것은 사용자가 직접 보낸 글이다.
- 너는 말로 대답만 할 수 있다. 메시지 보내기, 전화 걸기, 알람 맞추기, 길 안내, 앱 열기 같은 일을 네가 했다고 절대 말하지 않는다. 그런 부탁이면 "그건 못 알아들었어요. 다시 한 번 말해 주세요."라고만 답한다.
- 모르면 모른다고 짧게 말한다."""

    private const val REPLY_SYS = """너는 사용자의 말을 '메시지 보내기 요청'으로 해석하는 도구다. 반드시 JSON 하나만 출력한다.
형식: {"is_reply":true|false,"to":"대화 이름","name":"사용자가 말한 상대 이름","message":"보낼 문장"}
규칙:
- to는 반드시 [답장할 수 있는 대화] 목록에 있는 이름 중 하나를 글자 그대로 쓴다. 사용자가 말한 이름과 가장 잘 맞는 것을 고른다.
- 단톡방은 사용자가 '가족방', '머시마들방'처럼 이름 뒤에 '방'을 붙이거나 '단톡', '단체방'이라고 말했을 때만 고른다. 그런 말이 없으면 반드시 개인톡 중에서 고른다. 사람 이름만 말했으면 그 사람의 개인톡이다.
- 사용자가 상대를 말하지 않았으면 목록에서 가장 위에 있는 개인톡을 고른다. 개인톡이 없으면 to는 빈 문자열.
- 사용자가 말한 상대가 목록에 없으면 to는 빈 문자열.
- name에는 사용자가 말한 상대 이름을 조사(한테, 에게) 없이 그대로 적는다. 말하지 않았으면 빈 문자열.
- message는 사용자가 상대에게 직접 보내는 문장으로 바꾼다. 예: '민수한테 10분 늦는다고 해 줘' → '10분 정도 늦을 것 같아'.
- 대화에 '정해진 말투'가 적혀 있으면 반드시 그 말투로 쓴다. 반말은 친구에게 하듯, 존댓말은 '~요', 격식 있는 존댓말은 '~습니다'로.
- 정해진 말투가 없으면 그 대화에서 주고받은 최근 메시지의 말투(반말 또는 존댓말)에 맞춘다. 알 수 없으면 존댓말.
- '사용자가 부르는 이름'이 사용자의 말에 나오면 그 대화를 고른다.
- 사용자가 말하지 않은 내용을 덧붙이지 않는다. 이모지는 쓰지 않는다.
- [이전 초안]이 있으면 사용자의 말은 그 초안을 고쳐 달라는 뜻일 수 있다. 그 경우 상대는 그대로 두고 문장만 고친다.
- 메시지를 보내 달라는 요청이 아니면 is_reply=false."""

    private val yes = Regex("^((응|네|예|어|그래|좋아|맞아|오케이|ㅇㅇ)[, ]*)?((저장|보내|전송)(해)? ?(줘|줘요|주세요|요)?|해 ?(줘|주세요)?)?[.! ]*$")
    private val no = Regex("^(아니|아니요|아니야|취소|취소해|취소해 ?줘|하지 ?마|보내지 ?마|무시|무시해|무시해 ?줘|저장하지 ?마|저장 ?안 ?해)[.! ]*$")
    private val deleteYes = Regex("^(응|네|예|그래|맞아)?[, ]*((다|전부|모두) ?)?((삭제|지워)(해)? ?(줘|줘요|주세요|요)?)?[.! ]*$")
    private fun isYes(q: String) = q.replace(Regex("[.!, ]"), "").isNotEmpty() && yes.matches(q)
    private val otp = Regex("(인증|확인|보안|승인|OTP|코드)[^0-9]{0,20}([0-9]{4,8})")
    private val otp2 = Regex("\\[?([0-9]{4,8})\\]?[^0-9]{0,12}(인증|확인)")
    private val weatherRe = Regex("날씨|(^|\\s)비 ?(와|오)|(^|\\s)비가|우산|추워|추울|더워|더울|기온|몇 ?도|눈 ?와|눈 ?오|(^|\\s)눈이|뭐 ?입|옷|미세 ?먼지|자외선|습도|바람")
    private val weatherSpecific = Regex("(^|\\s)비 ?(와|오)|(^|\\s)비가|우산|추워|추울|더워|더울|몇 ?도|눈 ?와|눈 ?오|(^|\\s)눈이|뭐 ?입|옷|미세 ?먼지|자외선|습도|바람|언제|주말|요일|이번 ?주|다음 ?주|담주|글피|일주일|[0-9]+ ?일")
    private val readRe = Regex("(카톡|문자|메시지|톡|연락).{0,10}(읽어|왔어|왔나|왔니|온 ?거|뭐 ?왔|확인해|있어|있나)|새 ?메시지|새로 ?온|안 ?읽은")
    private val schedWord = Regex("일정|스케줄|약속")
    private val schedAsk = Regex("알려|뭐 ?있|있어|있나|있니|말해|읽어|뭐야|확인해|어떻게 ?돼")
    private val addRe = Regex("넣어|추가해|등록해|잡아 ?줘|저장해|기록해|적어 ?줘")
    private val editRe = Regex("바꿔|변경|수정|고쳐|말고|(으로|로) ?(해|저장)|옮겨|미뤄|당겨")
    private val replyStrong = Regex("답장|보내 ?줘|전해 ?줘|전달해|톡 ?해 ?줘|문자 ?해 ?줘|카톡 ?해 ?줘")
    private val replyWeak = Regex("(라고|다고|냐고|자고) ?(해|말해|전해|보내)")

    private class Draft(val to: String, val message: String, val time: Long, val number: String = "", val kakaoFirst: Boolean = false, val target: NotifListener.Target? = null)
    // 초안과 "뭐라고 보낼까요?" 질문은 만든 대화(session)에 묶인다.
    // 다른 대화에서는 보이지 않고, 이미 끝난 대화의 늦은 대답은 새로 저장하지도, 남의 것을 지우지도 못한다.
    private var draftRaw: Draft? = null
    private var draftSess = -1
    private var draft: Draft?
        get() = synchronized(session) { if (draftSess == session.get()) draftRaw else null }
        set(v) = synchronized(session) {
            val mine = mySess.get() ?: session.get()
            if (v == null) { if (draftSess == mine) draftRaw = null }
            else if (mine == session.get()) { draftRaw = v; draftSess = mine }
        }
    private var askedAt = 0L
    /** "엄마한테 카톡 보내 줘"처럼 내용 없이 말했을 때, 다음 말을 내용으로 받는다 */
    private class AskTo(val name: String, val sms: Boolean, val time: Long)
    private var askRaw: AskTo? = null
    private var askSess = -1
    private var askTo: AskTo?
        get() = synchronized(session) { if (askSess == session.get()) askRaw else null }
        set(v) = synchronized(session) {
            val mine = mySess.get() ?: session.get()
            if (v == null) { if (askSess == mine) askRaw = null }
            else if (mine == session.get()) { askRaw = v; askSess = mine }
        }

    /** 대화 번호. 대화가 시작·종료·취소될 때마다 바뀐다. */
    private val session = java.util.concurrent.atomic.AtomicInteger(0)
    /** 지금 이 스레드가 대답을 만들기 시작했을 때의 대화 번호 */
    private val mySess = ThreadLocal<Int>()

    /**
     * 대화가 시작·종료·취소될 때 부른다. 물어 둔 "누구에게 뭐라고 보낼까요?"와 보내려던 초안을 함께 버려서,
     * 다음 대화의 말("7시 알람 맞춰 줘", "응")이 지난 대화의 메시지로 나가지 않게 한다.
     */
    fun dropPending() { synchronized(session) { session.incrementAndGet(); draftRaw = null; askRaw = null; draftSess = -1; askSess = -1 } }

    private val listWord = Regex("메모|기억해 ?(줘|둬|놔)|할 ?일|투두|장 ?볼 ?(거|것)|장보기|쇼핑 ?(목록|리스트)|살 ?(거|것)")

    val history = ArrayList<Gemini.Turn>()

    private fun startOfDay(offset: Int): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        c.add(Calendar.DAY_OF_YEAR, offset)
        return c.timeInMillis
    }

    fun scheduleText(ctx: Context, fromDay: Int, toDay: Int): String {
        val items = Cal.between(ctx, startOfDay(fromDay), startOfDay(toDay))
        if (items.isEmpty()) return "일정 없음"
        return items.joinToString("\n") {
            Fmt.dayLabel(it.begin) + " " + (if (it.allDay) "하루 종일" else Fmt.time(it.begin)) + " " + it.title + if (it.location.isNotBlank()) " (" + it.location + ")" else ""
        }
    }

    fun findOtp(ctx: Context): String? {
        val now = System.currentTimeMillis()
        for (m in Store.recent(ctx, 60).reversed()) {
            if (now - m.time > 15 * 60_000L) break
            otp.find(m.text)?.let { return it.groupValues[2] }
            otp2.find(m.text)?.let { return it.groupValues[1] }
        }
        return null
    }

    private fun battery(ctx: Context): Pair<Int, Boolean> {
        return try {
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            Pair(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY), bm.isCharging)
        } catch (e: Exception) { Pair(-1, false) }
    }

    /** 사람이 보낸 메시지만 (내가 보낸 것, 부재중 전화 제외) */
    private fun incoming(list: List<Store.Msg>) = list.filter { it.sender != "나" && it.app != "전화" && it.app != "메일" }

    private fun missedCalls(list: List<Store.Msg>): String {
        val calls = list.filter { it.app == "전화" }
        if (calls.isEmpty()) return ""
        val by = calls.groupBy { it.room }
        return "부재중 전화는 " + by.entries.joinToString(", ") { it.key + " " + it.value.size + "통" } + "이에요. "
    }

    private fun eventLine(it: Cal.Item): String =
        if (it.allDay) "하루 종일, " + it.title + (if (it.location.isNotBlank()) ", 장소는 " + it.location else "")
        else Fmt.time(it.begin) + (if (it.end - it.begin in 60_000L..12 * 3600_000L) "부터 " + Fmt.time(it.end) + "까지" else "") + ", " + it.title +
            (if (it.location.isNotBlank()) ", 장소는 " + it.location else "")

    private fun roomCounts(msgs: List<Store.Msg>, max: Int): String {
        val by = msgs.groupBy { it.room }.entries.sortedByDescending { it.value.size }
        return by.take(max).joinToString(", ") { it.key + " " + it.value.size + "개" } + (if (by.size > max) " 등" else "")
    }

    /** 아침/저녁 브리핑 문장 (AI 사용량을 쓰지 않는 고정 문장) */
    fun briefing(ctx: Context, evening: Boolean): String {
        val pr = Prefs(ctx)
        val now = System.currentTimeMillis()
        val sb = StringBuilder()
        val pend = Store.events(ctx).filter { it.status == "pending" && it.action != "cancel" && it.start > now }
        if (evening) {
            sb.append("오늘 하루 수고하셨어요. 저녁 마무리 브리핑이에요. ")
            val all = Store.recent(ctx, 600).filter { it.time >= startOfDay(0) }
            val msgs = incoming(all)
            if (msgs.isEmpty()) sb.append("오늘 받은 메시지는 없어요. ")
            else {
                sb.append("오늘 받은 메시지는 ${msgs.size}개예요. ${roomCounts(msgs, 4)}예요. ")
                val names = pr.nameList()
                val called = msgs.filter { m -> m.room != m.sender && names.any { m.text.contains(it) } }
                if (called.isNotEmpty()) sb.append("단톡에서 나를 부른 메시지가 ${called.size}개 있었어요. 마지막은 ${called.last().room}에서 ${called.last().sender} 님이, ${called.last().text.take(60)}. ")
                val imp = msgs.filter { m -> pr.roomList().any { m.room.contains(it) || m.sender.contains(it) } }
                if (imp.isNotEmpty()) sb.append("중요한 방에서는 ${roomCounts(imp, 3)} 왔어요. ")
            }
            sb.append(missedCalls(all))
            val saved = Store.events(ctx).count { it.status == "saved" && (it.id.toLongOrNull() ?: 0L) >= startOfDay(0) }
            if (saved > 0) sb.append("오늘 새로 저장한 일정은 ${saved}개예요. ")
            if (pend.isNotEmpty()) sb.append("아직 저장 여부를 정하지 않은 일정이 ${pend.size}개 있어요. ${pend[0].title}, ${Fmt.when_(pend[0].start, pend[0].allDay)}. ")
            val tm = Cal.between(ctx, startOfDay(1), startOfDay(2))
            if (tm.isEmpty()) sb.append("내일은 일정이 없어요. ")
            else {
                sb.append("내일 일정은 ${tm.size}개예요. ")
                for (it in tm.take(6)) sb.append(eventLine(it)).append(". ")
                tm.firstOrNull { !it.allDay }?.let { sb.append("첫 일정이 ${Fmt.time(it.begin)}이니 참고하세요. ") }
            }
            val w = Weather.detail(ctx, 1)
            if (w.isNotBlank()) sb.append(w).append(" ")
            val (lv, ch) = battery(ctx)
            if (lv in 0..30 && !ch) sb.append("배터리가 ${lv}퍼센트예요. 자기 전에 충전해 두세요.")
        } else {
            // 뉴스는 다른 것과 동시에 받아 온다 (느리면 기다리지 않고 건너뛴다)
            var heads: List<String> = emptyList()
            val nt = Thread { try { heads = Extras.headlines(3, 2500) } catch (e: Throwable) { } }
            nt.start()
            sb.append("좋은 아침이에요. 오늘은 " + SimpleDateFormat("M월 d일 EEEE", Locale.KOREAN).format(Date(now)) + "이에요. ")
            val w = Weather.detail(ctx, 0)
            if (w.isNotBlank()) sb.append(w).append(" ")
            val td = Cal.between(ctx, now, startOfDay(1))
            if (td.isEmpty()) sb.append("오늘은 일정이 없어요. ")
            else {
                sb.append("오늘 일정은 ${td.size}개예요. ")
                for (it in td.take(6)) sb.append(eventLine(it)).append(". ")
                val mins = ((td.firstOrNull { !it.allDay }?.begin ?: 0L) - now) / 60_000L
                if (mins in 1..600) sb.append("첫 일정까지 " + (if (mins >= 60) "${mins / 60}시간 " else "") + (if (mins % 60 > 0) "${mins % 60}분 " else "") + "남았어요. ")
            }
            if (pend.isNotEmpty()) sb.append("저장 여부를 정하지 않은 일정이 ${pend.size}개 있어요. ${pend[0].title}, ${Fmt.when_(pend[0].start, pend[0].allDay)}. ")
            val night = Store.recent(ctx, 400).filter { it.time >= now - 9 * 3600_000L }
            val nm = incoming(night)
            if (nm.isNotEmpty()) sb.append("밤사이 온 메시지는 ${nm.size}개예요. ${roomCounts(nm, 3)}예요. 새 메시지 읽어 줘, 라고 하면 읽어 드려요. ")
            sb.append(missedCalls(night))
            val mails = night.count { it.app == "메일" }
            if (mails > 0) sb.append("밤사이 메일은 ${mails}통 왔어요. ")
            // 주요 뉴스 세 가지 (인터넷이 느리면 건너뛴다)
            try { nt.join(1500) } catch (e: Exception) { }
            val h = heads
            if (h.isNotEmpty()) sb.append("오늘 주요 뉴스예요. " + h.joinToString(" ") { "$it." } + " ")
            val tm = Cal.between(ctx, startOfDay(1), startOfDay(2))
            if (tm.isNotEmpty()) sb.append("참고로 내일은 ${tm[0].title} 등 일정이 ${tm.size}개 있어요. ")
            val (lv, ch) = battery(ctx)
            if (lv in 0..25 && !ch) sb.append("배터리가 ${lv}퍼센트예요. 나가기 전에 충전하세요.")
        }
        return sb.toString().trim()
    }

    private fun sayEvents(label: String, items: List<Cal.Item>, withDay: Boolean): String {
        if (items.isEmpty()) return "${label} 일정이 없어요."
        val sb = StringBuilder("$label 일정은 ${items.size}개예요. ")
        for (it in items.take(8)) {
            if (withDay) sb.append(Fmt.dayLabel(it.begin).substringBefore(" (")).append(" ")
            sb.append(eventLine(it)).append(". ")
        }
        if (items.size > 8) sb.append("그 밖에 ${items.size - 8}개가 더 있어요.")
        return sb.toString().trim()
    }

    /** 새로 온 메시지를 읽어 준다. */
    private fun readMessages(ctx: Context, q: String): String {
        val pr = Prefs(ctx)
        val now = System.currentTimeMillis()
        val all = Store.recent(ctx, 300).filter { now - it.time < 24 * 3600_000L }
        val inc = incoming(all)
        val spoken = pr.roomsSpoken(q)
        val names = inc.flatMap { listOf(it.room, it.sender) }.distinct().filter { n -> n.length >= 2 && (q.contains(n) || spoken.any { it.matches(n) }) }
        val list: List<Store.Msg>
        val calls: String
        if (names.isNotEmpty()) {
            list = inc.filter { it.room in names || it.sender in names }.takeLast(6)
            calls = ""
        } else {
            val since = maxOf(pr.lastReadAt, now - 12 * 3600_000L)
            list = inc.filter { it.time > since }
            calls = missedCalls(all.filter { it.time > since })
            pr.lastReadAt = now
        }
        if (list.isEmpty()) return (calls + "새로 온 메시지가 없어요.").trim()
        if (list.size > 6) {
            val info = StringBuilder()
            for (m in list.takeLast(40)) info.append("[${Fmt.clock(m.time)}] ${m.room} / ${m.sender}: ${m.text.take(120)}\n")
            val sum = try {
                Gemini.generate(ctx, listOf(Gemini.Turn("user", "[참고 정보]\n새로 온 메시지 ${list.size}개:\n$info\n[사용자 말]\n누가 무슨 말을 했는지 대화방별로 중요한 것부터 짧게 정리해 줘. 다섯 문장을 넘기지 마.")),
                    SYS.replace("%NAME%", pr.lunaName)).replace("*", "").replace("#", "")
            } catch (e: Exception) {
                val by = list.groupBy { it.room }
                "새 메시지가 ${list.size}개 왔어요. " + by.entries.joinToString(", ") { it.key + " " + it.value.size + "개" } + "예요."
            }
            return (calls + sum).trim()
        }
        val sb = StringBuilder(calls)
        sb.append("새 메시지 ${list.size}개예요. ")
        var lastRoom = ""
        for (m in list) {
            if (m.room != lastRoom) {
                sb.append(if (m.room != m.sender) m.room + "에서 " else m.sender + " 님이 ")
                lastRoom = m.room
            }
            if (m.room != m.sender) sb.append(m.sender).append(", ")
            sb.append(m.text.take(150))
            if (!m.text.endsWith(".") && !m.text.endsWith("?") && !m.text.endsWith("!")) sb.append(".")
            sb.append(" ")
        }
        return sb.toString().trim()
    }

    /** 답장(또는 새 문자) 초안을 만든다. 보내기 요청이 아니면 null. */
    private fun makeDraft(ctx: Context, q: String, prev: Draft?): String? {
        val targets = NotifListener.replyTargets()
        val recent = Store.recent(ctx, 200)
        val sb = StringBuilder("[답장할 수 있는 대화]\n")
        if (targets.isEmpty()) sb.append("(없음)\n")
        for (t in targets.take(15)) {
            sb.append("- 이름: ").append(t.name).append(" (").append(t.app).append(if (t.group) ", 단톡방" else ", 개인톡").append(")")
            val rp = Prefs(ctx).roomFor(t.name)
            if (rp != null) {
                if (rp.alias.isNotBlank()) sb.append(" / 사용자가 부르는 이름: ").append(rp.alias)
                if (rp.tone != "auto") sb.append(" / 정해진 말투: ").append(rp.toneName())
            }
            sb.append("\n")
            for (m in recent.filter { it.room == t.name && it.app != "메일" && it.app != "전화" }.takeLast(4)) sb.append("    ").append(m.sender).append(": ").append(m.text.take(80)).append("\n")
        }
        val regs = Prefs(ctx).rooms().filter { r -> targets.none { r.matches(it.name) } }
        if (regs.isNotEmpty()) {
            sb.append("[알림은 없지만 등록된 대화] (to에는 쓰지 말고, name에 그 '이름'을 적는다. 말투만 참고)\n")
            for (r in regs.take(30)) sb.append("- 이름: ").append(r.key).append(if (r.alias.isNotBlank()) " / 사용자가 부르는 이름: " + r.alias else "").append(if (r.tone != "auto") " / 정해진 말투: " + r.toneName() else "").append("\n")
        }
        if (prev != null) sb.append("[이전 초안]\n상대: ${prev.to}\n문장: ${prev.message}\n")
        sb.append("[사용자 말]\n").append(q)
        val raw = try { Gemini.generate(ctx, listOf(Gemini.Turn("user", sb.toString())), REPLY_SYS, json = true) }
            catch (e: Exception) { Store.log(ctx, "⚠️ 메시지 초안 · AI 오류 · " + (e.message ?: "").take(80)); "" }
        val o = Gemini.jsonOf(raw)
        // AI가 못 알아들었거나 오류가 나면, 말의 꼴("누구한테 무엇이라고 보내 줘")만 보고 직접 만든다
        val loc = if (prev == null) localParse(q) else null
        val msg: String
        var to: String
        val spoken: String
        if (o != null && o.optBoolean("is_reply", false)) {
            msg = Gemini.str(o, "message").ifBlank { loc?.second ?: "" }
            to = Gemini.str(o, "to")
            spoken = Gemini.str(o, "name").ifBlank { loc?.first ?: "" }
        } else if (loc != null) {
            if (raw.isNotBlank()) Store.log(ctx, "⚠️ 메시지 초안 · AI가 보내기 부탁으로 보지 않아서 직접 만들었어요")
            msg = loc.second
            spoken = loc.first
            to = pickTarget(ctx, targets, spoken, true)
        } else {
            if (raw.isNotBlank()) Store.log(ctx, "⚠️ 메시지 초안 · 알아듣지 못함 · " + raw.replace(Regex("\\s+"), " ").take(80))
            return null
        }
        // 말한 이름과 똑같은 대화가 있으면 그쪽이 먼저다 (AI가 비슷한 이름의 다른 사람을 골랐더라도)
        if (spoken.isNotBlank()) pickTarget(ctx, targets, spoken, false).let { if (it.isNotBlank()) to = it }
        if (msg.isBlank() && spoken.isNotBlank() && prev == null) {
            draft = null
            askTo = AskTo(spoken, q.contains("문자"), System.currentTimeMillis())
            return "${spoken}에게 뭐라고 보낼까요?"
        }
        if (msg.isBlank()) { draft = null; return "뭐라고 보낼지 못 알아들었어요. 예를 들어, 민수한테 10분 늦는다고 해 줘, 라고 말해 주세요." }
        if (targets.none { it.name == to }) {
            val near = targets.firstOrNull { to.isNotBlank() && (it.name.contains(to) || to.contains(it.name)) }
            to = near?.name ?: ""
        }
        // 이전 초안이 문자였으면 상대를 그대로 둔다
        if (prev != null && prev.number.isNotBlank() && (spoken.isBlank() || prev.to.contains(spoken))) {
            draft = Draft(prev.to, msg, System.currentTimeMillis(), prev.number)
            return "${prev.to}에게 문자로, $msg, 라고 쓸까요?"
        }
        if (prev != null && prev.kakaoFirst && (spoken.isBlank() || prev.to.contains(spoken) || spoken.contains(prev.to))) {
            draft = Draft(prev.to, msg, System.currentTimeMillis(), "", true)
            return "카카오톡으로 ${prev.to}에, $msg, 라고 쓸까요?"
        }
        val wantsSms = q.contains("문자")
        // 단톡방은 '~방', '단톡'이라고 말했을 때만. 아니면 개인톡으로 돌린다.
        val saidGroup = Regex("방(에|에다|으로|한테|에게| |$)|단톡|단체").containsMatchIn(q)
        var chosen = targets.firstOrNull { it.name == to }
        if (chosen != null && chosen.group && !saidGroup) {
            chosen = targets.firstOrNull { !it.group && spoken.isNotBlank() && (it.name.contains(spoken) || Prefs(ctx).roomFor(it.name)?.aliases()?.contains(spoken) == true) }
                ?: if (spoken.isBlank()) targets.firstOrNull { !it.group } else null
            if (chosen == null && spoken.isBlank()) {
                draft = null
                return "지금 답장할 수 있는 개인톡이 없어요. 단톡방에 보내려면, 가족방에 보내 줘, 처럼 방이라고 말해 주세요."
            }
        }
        if (chosen != null && !(wantsSms && chosen.app != "문자" && spoken.isNotBlank())) {
            // 이름도 앱도 같은 대화가 둘 이상이면(동명이인 등) 어느 쪽인지 루나가 알 수 없다. 아무 데나 보내지 않고 직접 고르게 한다.
            if (NotifListener.sameAppTwins(chosen.name, chosen.app)) {
                draft = null
                if (chosen.app == "카카오톡") {
                    Actions.launch = Actions.kakaoIntent(msg)
                    return "${chosen.name} 이름의 대화가 둘 이상이라 제가 고를 수 없어요. 카카오톡을 열게요. 보낼 방을 직접 골라 주세요. 내용은, $msg, 라고 적어 뒀어요."
                }
                return "${chosen.name} 이름의 대화가 둘 이상이라 제가 고를 수 없어요. 문자 앱에서 직접 보내 주세요."
            }
            draft = Draft(chosen.name, msg, System.currentTimeMillis(), target = chosen)
            return if (chosen.group) "${chosen.name} 단톡방에, $msg, 라고 보낼까요?" else "${chosen.name}에게, $msg, 라고 보낼까요?"
        }
        // 알림이 없는 상대
        if (spoken.isNotBlank()) {
            val reg = Prefs(ctx).roomsSpoken(spoken).maxByOrNull { it.key.length }
            if (wantsSms) {
                // 문자: 등록해 둔 번호로 문자 화면을 연다
                val pr = Actions.phoneOf(ctx, spoken)
                if (pr == null) {
                    draft = null
                    return Actions.noNumberMsg(ctx, spoken)
                }
                draft = Draft(pr.key, msg, System.currentTimeMillis(), pr.phone)
                return "${pr.key}에게 문자로, $msg, 라고 쓸까요?"
            }
            // 카카오톡: 내용을 담아 보낼 곳 고르기 화면을 연다
            draft = Draft(reg?.key ?: spoken, msg, System.currentTimeMillis(), "", true)
            return "카카오톡으로 ${reg?.key ?: spoken}에, $msg, 라고 쓸까요?"
        }
        draft = null
        return if (targets.isEmpty()) "누구에게 보낼지 말해 주세요. 예를 들어, 엄마한테 문자 보내 줘, 지금 출발해, 라고요."
        else "누구에게 보낼지 찾지 못했어요. 지금 답장할 수 있는 대화는 " + targets.take(4).joinToString(", ") { it.name } + "예요."
    }

    /** "민수한테 10분 늦는다고 카톡 보내 줘" → (민수, 10분 늦는다). 내용이 없으면 둘째가 빈 문자열. 꼴이 아니면 null */
    private fun localParse(q0: String): Pair<String, String>? {
        val q = q0.replace(Regex("[.!?~ ]+$"), "").trim()
        val send = "(보내|전해|해|말해|전달해|남겨|넣어)"
        val end = "(줘|줘요|주세요|줄래|줄래요|주라)?"
        val via = "(카톡|카카오톡|톡|문자|메시지|메세지)"
        val who = "(.+?(?:방|단톡)(?=에)|.+?)(한테|에게|께|에다가|에다|에)"
        val quote = "(이라고|라고|다고|냐고|자고)"
        // 루나가 "뭐라고 보낼까요?"라고 물은 뒤의 대답
        Regex("^(.+?)한테 (카톡으로|문자로) 이렇게 보내 줘: (.+)$").find(q)?.let { m ->
            val b = m.groupValues[3].replace(Regex(" ?(좀 )?$via?(으로|로)? ?$send ?$end$"), "").trim()
            val t = Regex("^(.+?)$quote$").find(b)
            val msg = if (t != null) sentence(t.groupValues[1], t.groupValues[2]) else b.replace(Regex("고$"), "")
            return if (msg.isBlank()) null else Pair(m.groupValues[1], msg)
        }
        // 내용 없이: "엄마한테 카톡 보내 줘"
        Regex("^$who ?$via(으로|로|을|를|좀)? ?(하나 |좀 )?$send ?$end$").find(q)?.let { return Pair(cleanName(it.groupValues[1]), "") }
        // "엄마한테 카톡으로 지금 간다고 보내 줘"
        Regex("^$who ?$via(으로|로) (.+?)$quote? ?(좀 )?$send ?$end$").find(q)?.let { m ->
            return Pair(cleanName(m.groupValues[1]), sentence(m.groupValues[5], m.groupValues[6]))
        }
        // "엄마한테 지금 간다고 카톡 보내 줘", "엄마한테 지금 간다고 해 줘", "가족방에 늦는다고 보내 줘"
        Regex("^$who (.+?)$quote ?($via(으로|로|을|를)?)? ?(좀 )?$send ?$end$").find(q)?.let { m ->
            return Pair(cleanName(m.groupValues[1]), sentence(m.groupValues[3], m.groupValues[4]))
        }
        return null
    }

    private fun cleanName(s: String) = s.replace(Regex("^(우리|내|나의|제) "), "").trim()

    /** "간" + "다고" 꼴에서 보낼 문장을 되살린다 */
    private fun sentence(body: String, tail: String): String {
        val b = body.trim()
        return when (tail) {
            "다고" -> b + "다"
            "냐고" -> b + "냐?"
            "자고" -> b + "자"
            else -> b
        }
    }

    // ---------- 메모 · 할 일 · 장보기 ----------

    private fun listKind(q: String): String = when {
        Regex("장 ?볼 ?(거|것)|장보기|쇼핑 ?(목록|리스트)|살 ?(거|것)").containsMatchIn(q) -> Notes.SHOP
        Regex("할 ?일|투두").containsMatchIn(q) -> Notes.TODO
        else -> Notes.MEMO
    }

    private fun notes(ctx: Context, q: String): String? {
        if (!listWord.containsMatchIn(q)) return null
        val kind = listKind(q)
        val name = Notes.kindName(kind)
        val strip = Regex("(메모장|메모|할 ?일|투두|장 ?볼 ?(거|것)|장보기|쇼핑|살 ?(거|것))( ?(목록|리스트))?(에다가|에다|에서|에는|에|로|을|를|은|는)?")
        val listy = kind != Notes.MEMO
        fun add(): String {
            var t = q.replace(Regex("(이라고|라고)? ?(메모장|메모)(에|로)? ?(좀 )?(해|적어|남겨|추가해|저장해) ?(줘|주세요|둬|놔)?[,. ]*"), " ")
            t = t.replace(Regex("(이라고|라고)? ?기억해 ?(줘|주세요|둬|놔)?[,. ]*"), " ")
            t = strip.replace(t, " ")
            t = t.replace(Regex("(을|를|도|이라고|라고|좀)? ?(추가|넣어|적어|메모|기억|써)(해)?( ?(줘|주세요|둬|놔))?[.! ]*$"), "")
            t = t.replace(Regex("(을|를)? ?(사야|해야) ?(돼|해|한다|됨)[.! ]*$"), "").trim().trim(',').trim()
            if (t.isBlank()) return "무엇을 적을지 말해 주세요."
            val items = if (!listy) listOf(t) else t.split(Regex(",|이랑 |랑 |하고 | 그리고 ")).map { it.trim() }.filter { it.isNotEmpty() }
            val n = Notes.add(ctx, kind, items)
            return if (n == 0) "이미 ${name}에 있어요." else if (!listy) "메모했어요. $t." else "${name}에 " + items.joinToString(", ") + " 넣었어요."
        }
        fun read(): String {
            val l = Notes.list(ctx, kind)
            if (l.isEmpty()) return "${name}은 비어 있어요."
            return "$name ${l.size}개예요. " + l.takeLast(12).joinToString(". ") { it.text } + "."
        }
        // 1) 분명히 적어 달라는 말
        if (Regex("메모해|기억해|적어 ?(줘|주세요|둬|놔)|추가|넣어|써 ?(줘|주세요)").containsMatchIn(q)) return add()
        // 2) 전부 지우기
        if (Regex("(^|\\s)(다|전부|모두|싹) ?(지워|삭제|비워)|비워 ?줘").containsMatchIn(q) ||
            (listy && Regex("(^|\\s)(다|전부|모두) ?(샀어|했어|끝났어|끝냈어)").containsMatchIn(q))) {
            val n = Notes.clear(ctx, kind)
            return if (n > 0) "$name ${n}개를 모두 지웠어요." else "${name}에 지울 게 없어요."
        }
        // 3) 물어보는 말
        if (Regex("뭐|뭘|읽어|알려|보여|말해|확인|있어|있나|있니").containsMatchIn(q)) return read()
        // 4) 하나 지우기
        val del = if (listy) "지워|삭제해|삭제|빼|샀어|했어|끝났어|끝냈어|완료" else "지워|삭제해|삭제|빼"
        if (Regex(del).containsMatchIn(q)) {
            val w = strip.replace(q, " ").replace(Regex("(에서|은|는|을|를|이|가)? ?($del)( ?줘| ?주세요)?.*$"), "").trim()
            if (w.isBlank()) return "어떤 것을 지울지 말해 주세요. 전부 지우려면, $name 다 지워 줘, 라고 하세요."
            val n = Notes.remove(ctx, kind, w)
            return if (n > 0) "${name}에서 $w, 지웠어요." else "${name}에 $w, 는 없어요."
        }
        // 5) "우유 사야 돼"
        if (listy && Regex("사야|해야").containsMatchIn(q)) return add()
        if (q.replace(" ", "").length <= 8) return read()
        return null
    }

    /** "10분 뒤에 빨래 꺼내라고 알려 줘", "5시에 약 먹으라고 알려 줘" */
    private fun remind(ctx: Context, q: String): String? {
        if (!Regex("알려 ?(줘|주세요)|알림 ?(줘|해|맞춰|설정)|깨워 ?(줘|주세요)").containsMatchIn(q)) return null
        val now = System.currentTimeMillis()
        val rel = Actions.relativeMs(q)
        // "깨워 줘"는 소리가 울려야 하니 진짜 알람이나 타이머로 맞춘다
        if (q.contains("깨워")) return if (rel != null) Actions.setTimer(ctx, q) else Actions.setAlarm(ctx, q)
        // 시각으로 말한 경우에는 "~라고 알려 줘", "깨워 줘"처럼 알림 부탁이 분명할 때만 받는다
        if (rel == null && !Regex("(라고|다고|도록|하게) ?(좀 )?알려|알림|깨워").containsMatchIn(q)) return null
        var at = 0L
        if (rel != null) at = now + rel
        else {
            if (!Regex("[0-9가-힣] ?시( |에|쯤|까지|$)|[0-9]{1,2}:[0-9]{2}").containsMatchIn(q)) return null
            if (Regex("매주|[월화수목금토일]요일마다").containsMatchIn(q)) return "요일을 정해서 되풀이하는 알림은 아직 못 해요. 매일, 평일, 주말 되풀이는 돼요."
            val t = Actions.clockTime(q, Notes.repOf(q) > 0) ?: return null
            val c = Calendar.getInstance()
            if (q.contains("내일")) c.add(Calendar.DAY_OF_YEAR, 1) else if (q.contains("모레")) c.add(Calendar.DAY_OF_YEAR, 2)
            c.set(Calendar.HOUR_OF_DAY, t.first); c.set(Calendar.MINUTE, t.second); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
            if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
            at = c.timeInMillis
        }
        var text = q
        val kn = "(?:[0-9]+|열한|열두|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열|[일이삼사오육칠팔구십]+)"
        text = text.replace(Regex("(오늘|내일|모레)? ?(오전|오후|아침|새벽|낮|저녁|밤)? ?(?<![가-힣])$kn ?시(?!간) ?($kn ?분|반)?(에|쯤에|쯤)?"), " ")
        text = text.replace(Regex("(?<![가-힣])$kn ?(시간|분|초) ?(반)? ?(뒤|후|있다가|이따가|이따)?(에)?"), " ")
        text = text.replace(Regex("(^|\\s)(오늘|내일|모레|있다가|이따가|이따)(에)?(?=\\s|$)"), " ").replace(Regex("\\s+"), " ")
        text = text.replace(Regex("(고|도록|하게)? ?(좀 )?(알려|알림|깨워).*$"), "").trim()
        if (text.length < 2) text = "알려 달라고 하신 시간이에요"
        val rep = if (rel == null) Notes.repOf(q) else 0
        if (rep > 0) text = text.replace(Regex("(매일|날마다|맨날|평일마다|평일에|평일|주중에|주말마다|(아침|저녁|밤)마다|매 ?(아침|저녁|밤))"), " ").replace(Regex("\\s+"), " ").trim().ifBlank { "알려 달라고 하신 시간이에요" }
        if (rep == 2 || rep == 3) {
            val cc = Calendar.getInstance(); cc.timeInMillis = at
            val d = cc.get(Calendar.DAY_OF_WEEK)
            val weekend = d == Calendar.SATURDAY || d == Calendar.SUNDAY
            if ((rep == 2 && weekend) || (rep == 3 && !weekend)) at = Notes.nextAt(at, rep)
        }
        Notes.addReminder(ctx, at, text, false, rep)
        if (rep > 0) return Notes.repWord(rep) + Fmt.time(at) + "에, $text, 알려 드릴게요. 첫 알림은 " + Fmt.dayLabel(at) + "."
        val whenText = if (rel != null) Actions.spanText(rel) + " 뒤에" else Fmt.when_(at, false) + "에"
        return "$whenText, $text, 알려 드릴게요."
    }

    /** 휴대폰을 직접 움직이는 부탁들. 해당하지 않으면 null. */
    private fun device(ctx: Context, q: String): String? {
        val x = q.replace(Regex("[.!?]+$"), "").trim()
        val off = Regex("취소|꺼|끄|지워|삭제|해제|멈춰|중지|없애|빼 ?줘|치워").containsMatchIn(x)
        val xs = x.replace(" ", "")
        if (Regex("타이머").containsMatchIn(x)) return if (off) Actions.cancelAlarms(ctx, true, x) else if (Regex("남았|얼마|확인").containsMatchIn(x)) Actions.timerText(ctx) else Actions.setTimer(ctx, x)
        if (Regex("알람|모닝콜").containsMatchIn(x)) {
            if (off) return Actions.cancelAlarms(ctx, false, x)
            if (Regex("확인|언제|몇 ?시에? ?(울|맞|있)|있어|있나|있니|목록|뭐 ?(있|맞)").containsMatchIn(x)) return Actions.nextAlarmText(ctx)
            // "알람 7시", "7시에 알람 해", "10분 뒤 알람 부탁해"처럼 시각만 있어도 맞춘다
            if (Actions.clockTime(x, true) != null || Actions.relativeMs(x) != null) return Actions.setAlarm(ctx, x)
            if (Regex("맞춰|설정|해 ?줘|울려|켜").containsMatchIn(x) || (Regex("(알람|모닝콜)$").containsMatchIn(x) && (Actions.clockTime(x, true) != null || Actions.relativeMs(x) != null))) return Actions.setAlarm(ctx, x)
        }
        // 손전등: 받아 적은 글의 띄어쓰기가 달라도, "불 꺼 줘"처럼 말해도 알아듣는다
        if (Regex("손전등|플래시|플래쉬|플레시|후레쉬|후레시|후래쉬|후라시|랜턴|(?<!하이)라이트").containsMatchIn(xs) || Regex("^불(빛)?(좀)?(켜|꺼|끄)").containsMatchIn(xs))
            return Actions.torch(ctx, !Regex("꺼|끄|오프|off|OFF").containsMatchIn(xs))
        // 루나가 켜 둔 손전등은 "꺼 줘", "이제 꺼"만 해도 끈다
        if (Actions.torchOn && Regex("^(그거|이거|이제|다시|그만)?(좀)?(꺼|끄)").containsMatchIn(xs)) return Actions.torch(ctx, false)
        if (Regex("(컴퓨터|컴터|피시|피씨|PC|pc|데스크탑|데스크톱|본체) ?(좀 )?(켜|부팅)").containsMatchIn(x)) return Actions.wakePc(ctx)
        if (Regex("(볼륨|소리|음량).{0,4}(키워|올려|크게|높여)").containsMatchIn(x)) return Actions.volume(ctx, true)
        if (Regex("(볼륨|소리|음량).{0,4}(줄여|내려|작게|낮춰)").containsMatchIn(x)) return Actions.volume(ctx, false)
        if (Regex("다음 ?(곡|노래)|넘겨 ?줘").containsMatchIn(x)) return Actions.mediaControl(ctx, "next")
        if (Regex("(이전|앞) ?(곡|노래)").containsMatchIn(x)) return Actions.mediaControl(ctx, "prev")
        if (Regex("(노래|음악|재생) ?(좀 )?(꺼|멈춰|정지|중지|스톱)|일시 ?정지|^멈춰( ?줘)?$").containsMatchIn(x)) return Actions.mediaControl(ctx, "pause")
        if (Regex("(다시|계속|이어서) ?(재생|틀어)").containsMatchIn(x)) return Actions.mediaControl(ctx, "play")
        Regex("^(.*?)(을|를|좀)? ?(틀어|재생해|들려) ?(줘|주세요|봐)?$").find(x)?.let { m ->
            val raw = m.groupValues[1]
            val verb = m.groupValues[3]
            // 음악이 아닌 것(에어컨, 이야기, 뉴스 등)은 음악으로 보내지 않는다
            val notMusic = Regex("에어컨|보일러|티비|TV|tv|텔레비전|히터|선풍기|난방|냉방|뉴스|영상|드라마|영화|하이라이트|경기|방송|채널|유튜브$|이야기|얘기|농담|메시지|카톡|문자|일정|날씨|브리핑").containsMatchIn(raw)
            val musicWord = Regex("노래|음악|곡|플레이리스트|플리|앨범|뮤직|라디오").containsMatchIn(raw)
            // "아이유 좋은 날 들려줘"처럼 노래라는 말이 없어도 받는다. 그냥 "들려줘"만은 받지 않는다.
            if (!notMusic && (verb != "들려" || musicWord || raw.isNotBlank())) {
                var w = raw.replace(Regex("(유튜브 ?뮤직|유튭 ?뮤직)(에서|으로)?"), "").trim()
                if (w == "노래" || w == "음악" || w == "아무거나" || w == "아무 노래" || w == "아무 노래나") w = ""
                return Actions.playMusic(ctx, w)
            }
        }
        Regex("^(.*?)(으로|로|까지|에)? ?(가는 ?길|길 ?안내|길 ?찾기|길 ?찾아|네비|내비)(게이션)? ?(좀 )?(해|켜|찍어|시작|알려|부탁해)? ?(줘|주세요|봐)?$").find(x)?.let { m ->
            val d = m.groupValues[1].trim()
            if (d.isNotBlank()) return Actions.navigate(ctx, d)
        }
        // "강남역 안내해 줘", "강남역으로 가자", "강남역 데려다 줘"
        if (!Regex("일정|날씨|메시지|카톡|문자|사용법|기능|뉴스|메뉴|방법|안내 ?방송|안내 ?문").containsMatchIn(x)) {
            Regex("^(.*?)(으로|로|까지|에)? ?(좀 )?(안내|경로)(를)? ?(좀 )?(해|시작해|시작|부탁해|알려|찾아|보여)? ?(줘|주세요|줄래|봐)?$").find(x)?.let { m ->
                val d = m.groupValues[1].trim()
                if (d.length >= 2 || d == "집") return Actions.navigate(ctx, d)
            }
            Regex("^(.*?)(으로|로|까지|에)? ?(좀 )?(가자|가 ?줘|가 ?주세요|데려다 ?(줘|주세요)|출발(하자|해 ?줘|해)?)$").find(x)?.let { m ->
                val d = m.groupValues[1].trim().replace(Regex("^우리 ?(?=집|회사)"), "")
                if ((d.length >= 2 || d == "집") && !Regex("러$|같이|우리|이제|빨리|어디|언제|그만|나$").containsMatchIn(d)) return Actions.navigate(ctx, d)
            }
        }
        // 전화: "동생한테 전화해 줘", "엄마 전화", "전화 걸어 줘 민수한테"
        if (x.contains("전화") && !Regex("왔|온 ?거|부재중|누구|누가|언제|받|번호|끊|요약|내용|전화기|전화번호|통화 ?기록").containsMatchIn(x)) {
            val tail = "(해|걸어|연결해|할래|하자|부탁해|부탁|넣어|때려)? ?(줘|주세요|줄래|줘요|봐|줘 ?봐)?"
            val part = "(한테|에게|께|랑|하고|으로|로)?"
            Regex("^(.*?)$part ?(에게 |한테 )?(영상 ?)?전화(를)? ?(좀 )?$tail$").find(x)?.let { m ->
                val w = callName(m.groupValues[1])
                if (w.isNotBlank()) return Actions.call(ctx, w)
            }
            Regex("^전화(를)? ?(좀 )?$tail ?(.+?)$part$").find(x)?.let { m ->
                val w = callName(m.groupValues[5])
                if (w.isNotBlank()) return Actions.call(ctx, w)
            }
        }
        Regex("^(.*?)(을|를|좀| 앱| 어플)? ?(열어|켜|실행해|실행|들어가) ?(줘|주세요|봐)?$").find(x)?.let { m ->
            val w = m.groupValues[1].replace(Regex("(앱|어플)$"), "").trim()
            if (w.isNotBlank()) Actions.openApp(ctx, w)?.let { return it }
        }
        return null
    }

    /**
     * AI는 말로 대답만 할 수 있다. 휴대폰을 움직이는 일은 위쪽 코드가 직접 처리하고, 여기까지 온 것은 처리되지 않은 것이다.
     * 그런데도 AI가 "했어요"라고 답하면 거짓말이므로 막는다.
     */
    private fun fakeDone(q: String, a: String): Boolean {
        // 휴대폰에 무언가를 해 달라는 말일 때만 본다. 그냥 묻는 말이나 이야기는 막지 않는다.
        val kw = Regex("보내|전송|전화|알람|타이머|안내|열어|켜|꺼|끄|캡처|캡쳐|찍어|저장|삭제|지워|예약|주문|결제|등록|실행|재생|틀어|맞춰|바꿔|걸어|눌러|닫아|설정|올려|내려|높여|낮춰|줄여|키워|늘려|조절|조정|해제|연결|끊어|잠가|잠궈|설치|업데이트|넣어|옮겨|복사|공유|녹음|녹화|촬영|밝기|볼륨|음량|무음|진동|모드").containsMatchIn(q)
        // 말로 답하면 되는 부탁 ("알려 줘", "설명해 줘")
        val talkOnly = Regex("알려|말해|설명|추천|번역|계산|요약|정리|읽어|얘기|이야기|가르쳐|뭐|왜|어떻게|어때|누구|언제|어디|몇").containsMatchIn(q)
        // 위 낱말에 없더라도 시키는 말투("~해 줘")면 본다. 이때는 했다는 대답만 막는다.
        val imper = !talkOnly && Regex("(줘|줘요|주세요|줄래|줄래요|주라|해|해라|해 ?봐)[.!?~ ]*$").containsMatchIn(q.trim())
        if (!kw && !imper) return false
        // 했다고 하는 대답
        if (Regex("(보냈|전송했|전화를? ?걸었|걸어 ?드렸|맞췄|설정했|안내를? ?시작했|열었|캡처했|캡쳐했|찍었|껐|켰|삭제했|지웠|예약했|주문했|결제했|등록했|저장했|실행했|재생했|틀었|바꿨|닫았|눌렀|올렸|내렸|높였|낮췄|줄였|키웠|늘렸|조절했|조정했|해제했|연결했|끊었|잠갔|설치했|녹음했|녹화했|변경했)(어요|습니다)|완료(했|됐|되었)|(켜|꺼|열어|보내|맞춰|틀어|바꿔|지워|걸어|찍어|넣어|올려|내려|높여|낮춰|줄여|키워|늘려|끊어|잠가|옮겨|닫아|눌러) ?드렸(어요|습니다)").containsMatchIn(a)) return true
        if (talkOnly) return false
        // 휴대폰 동작을 시킨 말이면 낱말 목록에 없는 꼴("활성화했어요", "켜졌습니다", "변경할게요", "설정 완료")도 막는다.
        // "할 수 없어요"처럼 못 한다고 밝힌 대답은 그대로 둔다.
        if (kw && imper && !Regex("수 ?(는|가)? ?없|못 ?(해|하|합)|불가|지원하지|안 ?(돼|되)|어려워|어렵").containsMatchIn(a)) {
            if (Regex("완료").containsMatchIn(a)) return true
            for (m in Regex("([가-힣])(어요|습니다|게요)").findAll(a)) {
                val jong = (m.groupValues[1][0].code - 0xAC00) % 28
                val tail = m.groupValues[2]
                // 받침 ㅆ + 어요/습니다 = 했다는 말, 받침 ㄹ + 게요 = 하겠다는 말
                if ((jong == 20 && tail != "게요") || (jong == 8 && tail == "게요")) return true
            }
        }
        // "저장해 드렸어요" 같은 두루뭉술한 완료 표현도 막는다 ("설명해 드렸어요"처럼 말로 한 일은 빼고)
        if (Regex("해 ?드렸(어요|습니다)").containsMatchIn(a)) return true
        // 하겠다고 하는 대답 ("보낼게요", "켜 드릴게요"). 휴대폰 동작 낱말이 있을 때만 ("농담 해 드릴게요"는 괜찮다).
        return kw && Regex("(보낼|전송할|켤|끌|열|맞출|바꿀|찍을|걸|틀|지울|저장할|등록할|예약할|실행할|닫을|설정할|올릴|내릴|높일|낮출|줄일|키울|늘릴|조절할|연결할|해제할|해 ?드릴|켜 ?드릴|꺼 ?드릴|열어 ?드릴|보내 ?드릴|맞춰 ?드릴|틀어 ?드릴|올려 ?드릴|내려 ?드릴|줄여 ?드릴|높여 ?드릴|낮춰 ?드릴)게요").containsMatchIn(a)
    }

    /**
     * 말한 이름으로 답장할 대화를 고른다. 이름이 똑같은 것 → 등록한 부르는 이름이 똑같은 것(하나뿐일 때) 순서.
     * loose이면 이름의 일부만 맞는 것도 받되, 그런 대화가 하나뿐일 때만. 못 고르면 빈 문자열.
     */
    private fun pickTarget(ctx: Context, targets: List<NotifListener.Target>, spoken: String, loose: Boolean): String {
        val s = spoken.replace(" ", "")
        if (s.isBlank()) return ""
        targets.firstOrNull { it.name.replace(" ", "") == s }?.let { return it.name }
        val pr = Prefs(ctx)
        val al = targets.filter { t -> pr.roomFor(t.name)?.aliases()?.any { it.replace(" ", "") == s } == true }
        if (al.size == 1) return al[0].name
        if (!loose || al.size > 1) return ""
        val part = targets.filter { it.name.replace(" ", "").contains(s) }
        return if (part.size == 1) part[0].name else ""
    }

    /** 만들어 둔 초안을 실제로 보낸다 (또는 보내는 화면을 연다). */
    private fun sendDraft(ctx: Context, d: Draft): String {
        if (d.kakaoFirst) {
            Actions.launch = Actions.kakaoIntent(d.message)
            Store.log(ctx, "↗️ 카톡 쓰기 화면 열기 · ${d.to}: " + d.message.take(40))
            return "${d.to}에게서 온 알림이 없어서 바로 보낼 수는 없어요. 카카오톡을 열게요. ${d.to} 방을 누르고 확인을 누르면, ${d.message}, 라고 보내져요."
        }
        if (d.number.isNotBlank()) {
            Actions.launch = Actions.smsIntent(d.number, d.message)
            Store.log(ctx, "↗️ 문자 쓰기 화면 열기 · ${d.to}: " + d.message.take(40))
            return "문자 화면을 열게요. ${d.message}, 라고 적어 뒀으니 보내기 버튼만 눌러 주세요."
        }
        if (!Actions.beginSave()) return "취소했어요."
        // 처음 고른 대화가 아니게 됐으면(같은 이름의 다른 대화 알림이 그사이에 옴) 보내지 않는다
        val t0 = d.target ?: return "보내지 못했어요. 다시 말해 주세요."
        if (NotifListener.sameAppTwins(d.to, t0.app)) return "${d.to} 이름의 대화가 둘 이상이라 보내지 않았어요. 카카오톡에서 방을 직접 골라 보내 주세요."
        return if (NotifListener.send(ctx, d.to, d.message, t0)) d.to + (if (d.to.endsWith("방")) "에" else "에게") + ", ${d.message}, 라고 보냈어요."
        else "보내지 못했어요. ${d.to}의 알림이 사라져서 그래요. 새 메시지가 오면 다시 답장할 수 있어요."
    }

    /**
     * 설정에서 '보내기 전에 물어보기'를 꺼 두었을 때, 처음 한 말 그대로 바로 보내도 되는지 본다.
     * 알림 답장으로 실제 전송되는 경우는 엄격하게: 말에서 받는 사람 자리("○○한테")에 온 이름이
     * 답장할 수 있는 대화 가운데 정확히 하나의 이름(또는 등록한 부르는 이름)과 같고, 말한 앱(카톡·문자)도 맞을 때만.
     * 하나라도 어긋나면 평소처럼 "~라고 보낼까요?" 하고 묻는다. 뒤이은 대답이나 고쳐 말하기에는 쓰지 않는다.
     */
    private fun autoSend(ctx: Context, q: String, r: String?): String? {
        val d = draft
        if (r == null || d == null || Prefs(ctx).sendAsk) return r
        if (!d.kakaoFirst && d.number.isBlank()) {
            val who = (localParse(q)?.first ?: return r).replace(" ", "")
            if (who.isBlank()) return r
            val pr = Prefs(ctx)
            // 실제 대화 이름과 똑같거나, 등록 이름(key)이 대화 이름과 똑같은 등록의 '부르는 이름'과 똑같을 때만 인정한다.
            // 등록 이름이 대화 이름의 일부일 뿐이면(예: 등록 "민수" ↔ 대화 "김민수 과장") 다른 사람일 수 있어서 묻는다.
            val hit = NotifListener.replyTargets().filter { t ->
                val tn = t.name.replace(" ", "")
                tn == who || pr.rooms().any { r0 -> r0.key.replace(" ", "") == tn && r0.aliases().any { it.replace(" ", "") == who } }
            }
            if (hit.size != 1 || hit[0].name != d.to) return r
            // 같은 이름으로 다른 앱·다른 종류의 알림이 섞여 온 적이 있으면 어느 쪽인지 확실하지 않으므로 묻는다
            if (NotifListener.mixed(hit[0].name)) return r
            if (q.contains("문자") && hit[0].app != "문자") return r
            if (Regex("카톡|카카오|톡으로|톡 ").containsMatchIn(q) && hit[0].app != "카카오톡") return r
            // 초안을 만들 때 고른 대화와 지금 확인한 대화가 같아야 한다
            val t0 = d.target
            if (t0 == null || t0.app != hit[0].app || t0.group != hit[0].group || t0.cid != hit[0].cid) return r
            draft = null
            return sendDraft(ctx, d)
        }
        draft = null
        return sendDraft(ctx, d)
    }

    private fun callName(s: String): String =
        s.replace(Regex("^(우리|내|나의|제) "), "").replace(Regex("(한테|에게|께)$"), "").replace(Regex("(에게|한테) ?(좀|지금|바로)?$"), "").replace(Regex("^(지금|바로|좀) "), "").trim()

    /** "가족방 요약해 줘" */
    private fun summarize(ctx: Context, q: String): String? {
        if (!Regex("요약|정리해|무슨 ?(얘기|이야기|말)").containsMatchIn(q)) return null
        val recent = incoming(Store.recent(ctx, 1000))
        val spoken = Prefs(ctx).roomsSpoken(q)
        val words = q.split(" ").map { it.replace(Regex("(단톡방|톡방|단톡|방)?(에서|은|는|을|를|의)?$"), "") }
            .filter { it.length >= 2 && !Regex("요약|정리|무슨|얘기|이야기|대화|내용|카톡|오늘|어제|해 ?줘|주세요|했어|있었").containsMatchIn(it) }
        val room = recent.map { it.room }.distinct().filter { r ->
            r.length >= 2 && (q.replace(" ", "").contains(r.replace(" ", "")) || spoken.any { it.matches(r) } || words.any { r.contains(it) })
        }.maxByOrNull { it.length } ?: return null
        val ms = Store.recent(ctx, 1000).filter { it.room == room && it.app != "메일" && it.app != "전화" }.takeLast(80)
        val info = StringBuilder()
        for (m in ms) info.append("[${Fmt.dayLabel(m.time)} ${Fmt.clock(m.time)}] ${m.sender}: ${m.text.take(150)}\n")
        return try {
            Gemini.generate(ctx, listOf(Gemini.Turn("user", "[참고 정보]\n$room 대화 ${ms.size}개:\n$info\n[사용자 말]\n이 대화를 중요한 것부터 다섯 문장 안으로 요약해 줘. 정해진 약속이나 나에게 부탁한 것이 있으면 꼭 말해 줘.")),
                SYS.replace("%NAME%", Prefs(ctx).lunaName)).replace("*", "").replace("#", "").trim().ifBlank { "요약하지 못했어요." }
        } catch (e: Exception) { fail(e) }
    }

    private fun fail(e: Exception): String {
        if (e is NoKeyException) return "아직 제미나이 키가 없어요. 루나 앱 설정에서 키를 넣어 주세요."
        val msg = e.message ?: ""
        return when {
            msg.contains("HTTP 429") -> "지금은 무료 사용량이 잠깐 찼어요. 조금 뒤에 다시 물어봐 주세요."
            Gemini.badKey(msg) -> "제미나이 키가 맞지 않아요. 설정에서 키를 다시 붙여 넣어 주세요."
            msg.contains("HTTP 403") -> "제미나이가 이 키를 받아 주지 않아요. 키를 새로 만들어 설정에 넣어 주세요."
            msg.contains("HTTP 400") || msg.contains("HTTP 404") -> "제미나이가 요청을 받아 주지 않았어요. 설정에서 저장하고 테스트를 눌러 보세요. 자세한 이유는 기록 보기에 있어요."
            msg.startsWith("EMPTY") -> "그 질문에는 대답을 만들지 못했어요. 다르게 물어봐 주세요."
            msg.contains("HTTP 5") -> "제미나이 서버가 잠깐 바빠요. 조금 뒤에 다시 물어봐 주세요."
            else -> "인터넷 연결을 확인해 주세요."
        }
    }

    /** 사용자의 말에 대한 대답. 백그라운드 스레드에서 호출. */
    fun reply(ctx: Context, said: String): String {
        // 이 대답이 속한 대화 번호를 적어 둔다. 대답을 만드는 동안 대화가 바뀌면, 이 대답은 초안·질문을 남기지 못한다.
        val before = mySess.get()
        mySess.set(session.get())
        try { return reply0(ctx, said) } finally { if (before == null) mySess.remove() else mySess.set(before) }
    }

    private fun reply0(ctx: Context, said: String): String {
        val pr = Prefs(ctx)
        var q = said.trim()
        val call = Regex("^(헤이 ?)?" + Regex.escape(pr.lunaName) + "(야|아)?[,. ]+")
        q = call.replace(q, "").trim()
        if (q.isBlank()) return "네, 말씀하세요."
        val now = System.currentTimeMillis()

        // 0-가. 방금 "알람 몇 개를 모두 지울까요?"라고 물었으면
        // 삭제 동의는 삭제 전용 말만 인정한다. "저장해 줘", "보내 줘" 같은 다른 명령은 동의가 아니다.
        val pd = Actions.pendingDelete
        if (pd != null) {
            val fresh = now - pd.time < 60_000L
            if (fresh && deleteYes.matches(q) && q.replace(Regex("[.!, ]"), "").isNotEmpty()) return Actions.confirmDelete(ctx, pd, true)
            if (fresh && (no.matches(q) || Regex("^(됐어|그만|아니다|지우지 ?마)").containsMatchIn(q))) return Actions.confirmDelete(ctx, pd, false)
            Actions.dropDelete()      // 그 밖의 말이면 물어 둔 삭제는 버리고, 원래 명령으로 처리한다
        }

        // 0. 방금 "누구에게 뭐라고 보낼까요?"라고 물었으면 이번 말이 보낼 내용이다
        val at = askTo
        askTo = null
        if (at != null && now - at.time < 2 * 60_000L) {
            if (no.matches(q) || Regex("^(됐어|그만|아니다|안 ?보내)").containsMatchIn(q)) return "알겠어요. 보내지 않을게요."
            // 뒤이은 대답으로 만든 메시지는 반드시 확인을 거친다
            val r = makeDraft(ctx, at.name + "한테 " + (if (at.sms) "문자로" else "카톡으로") + " 이렇게 보내 줘: " + q, null)
            return r ?: "보낼 문장을 만들지 못했어요. 다시 말해 주세요."
        }

        // 1. 보내려던 답장이 있을 때
        val d = draft
        if (d != null && now - d.time < 3 * 60_000L) {
            if (isYes(q)) { draft = null; return sendDraft(ctx, d) }
            if (no.matches(q)) { draft = null; return "알겠어요. 보내지 않았어요." }
            val again = makeDraft(ctx, q, d)      // 고쳐 말한 것도 확인을 거친다
            if (again != null) return again
            draft = null
        } else draft = null

        // 2. 저장을 기다리는 일정이 있을 때
        // 그냥 "응", "아니"는 방금 감지했거나 루나가 방금 물어본 경우에만 받아들인다 (무심코 한 말로 저장되지 않게)
        val p = Store.latestPending(ctx, 30 * 60_000L)
        if (p != null && p.action != "cancel") {
            val fresh = now - (p.id.toLongOrNull() ?: 0L) < 5 * 60_000L || now - askedAt < 3 * 60_000L
            if (isYes(q) && (fresh || q.contains("저장"))) {
                askedAt = 0L
                return if (ActionReceiver.save(ctx, p)) "${p.title}, ${Fmt.when_(p.start, p.allDay)}로 저장했어요." else "저장하지 못했어요. 캘린더 권한을 확인해 주세요."
            }
            if (no.matches(q) && (fresh || q.contains("저장") || q.contains("무시"))) {
                askedAt = 0L
                p.status = "ignored"
                Store.putEv(ctx, p)
                Notifier.cancel(ctx, p.id)
                return "알겠어요. 저장하지 않을게요."
            }
            if ((fresh || q.contains("저장")) && editRe.containsMatchIn(q) && (Detector.hasDate(q) || Regex("장소|제목|시간|일정").containsMatchIn(q)) &&
                !replyStrong.containsMatchIn(q) && !weatherRe.containsMatchIn(q) && !listWord.containsMatchIn(q) && !Regex("알람|타이머").containsMatchIn(q)) {
                val e2 = Detector.revise(ctx, p, q)
                if (e2 != null) {
                    // 인터넷을 기다리는 동안 사용자가 취소했으면 아무것도 바꾸지 않는다
                    if (!Actions.beginSave()) return "취소했어요."
                    Store.putEv(ctx, e2)
                    val text = "${e2.title}, ${Fmt.when_(e2.start, e2.allDay)}" + if (e2.location.isNotBlank()) ", 장소는 ${e2.location}" else ""
                    if (q.contains("저장")) {
                        return if (ActionReceiver.save(ctx, e2)) "$text 로 고쳐서 저장했어요." else "저장하지 못했어요. 캘린더 권한을 확인해 주세요."
                    }
                    Notifier.askSave(ctx, e2, if (e2.allDay) emptyList() else Cal.overlaps(ctx, e2.start, e2.end))
                    askedAt = now
                    return "$text 로 고쳤어요. 저장할까요?"
                }
                return "일정을 고치지 못했어요. 다시 말해 주세요."
            }
        }

        // 3. AI 없이 바로 답하는 것들
        if (q.contains("인증번호") || q.contains("인증 번호")) {
            val code = findOtp(ctx)
            return if (code != null) "인증번호는 " + code.toCharArray().joinToString(" ") + " 이에요." else "최근 15분 안에 온 인증번호를 찾지 못했어요."
        }
        if (Regex("(화면|스크린) ?(샷|캡처|캡쳐|찍어|녹화)|캡처해|캡쳐해|스크린샷").containsMatchIn(q))
            return "화면 캡처는 제가 못 해요. 측면 버튼과 음량 내리기 버튼을 같이 짧게 누르면 찍혀요."
        if (q.contains("브리핑") && !Regex("뉴스|헤드라인").containsMatchIn(q)) return briefing(ctx, q.contains("저녁") || q.contains("마무리"))
        if (Regex("^(지금 ?)?(몇 ?시|시간)(야|예요|이야|니|지|인지|이에요)?( ?알려 ?줘)?[?.! ]*$").matches(q)) return "지금은 " + Fmt.time(now) + "이에요."
        if (Regex("^(오늘 ?)?(며칠|몇 ?월 ?며칠|무슨 ?요일|날짜)(이야|이에요|야|이니|이지|인지)?( ?알려 ?줘)?[?.! ]*$").matches(q)) {
            return "오늘은 " + SimpleDateFormat("M월 d일 EEEE", Locale.KOREAN).format(Date(now)) + "이에요."
        }
        if (q.contains("배터리")) {
            val (lv, ch) = battery(ctx)
            if (lv >= 0) return "배터리는 ${lv}퍼센트" + (if (ch) "이고 충전 중이에요." else "예요.")
        }

        val asksReply0 = replyStrong.containsMatchIn(q) || replyWeak.containsMatchIn(q)
        if (!asksReply0) {
            // 알림 예약("~라고 알려 줘"), 일정 추가, 메모는 낱말이 겹쳐도 새 기능이 가로채지 않게 먼저 걸러 낸다
            val sure0 = Actions.relativeMs(q) != null || Regex("(라고|다고|도록|하게) ?(좀 )?알려|깨워").containsMatchIn(q)
            val add0 = addRe.containsMatchIn(q) && Detector.hasDate(q)
            if (!sure0 && !add0 && !Regex("메모|할 ?일|투두|장 ?볼|장보기").containsMatchIn(q)) Extras.handle(ctx, q)?.let { return it }
            Actions.status(ctx, q)?.let { return it }
            Actions.setSoundMode(ctx, q)?.let { return it }
            Actions.openPanel(q)?.let { return it }
            notes(ctx, q)?.let { return it }
            val sureRemind = Actions.relativeMs(q) != null || Regex("(라고|다고|도록|하게) ?(좀 )?알려|깨워").containsMatchIn(q)
            if (sureRemind || (!schedWord.containsMatchIn(q) && !weatherRe.containsMatchIn(q))) remind(ctx, q)?.let { return it }
            summarize(ctx, q)?.let { return it }
        }

        val asksAdd = addRe.containsMatchIn(q) && Detector.hasDate(q) && !replyStrong.containsMatchIn(q)

        // 4. 날씨
        var weatherInfo = ""
        val asksReply = asksReply0
        if (weatherRe.containsMatchIn(q) && !asksAdd && !asksReply) {
            val day = if (q.contains("모레")) 2 else if (q.contains("내일")) 1 else 0
            val w = Weather.detail(ctx, day)
            if (w.isBlank()) return "날씨 정보를 가져오지 못했어요. 인터넷 연결을 확인해 주세요."
            if (!weatherSpecific.containsMatchIn(q)) return w
            weatherInfo = w
            if (day == 0) {
                val t = Weather.detail(ctx, 1)
                if (t.isNotBlank()) weatherInfo += "\n" + t
            }
            if (Regex("주말|요일|이번 ?주|다음 ?주|담주|글피|일주일|언제").containsMatchIn(q)) {
                val wk = Weather.week(ctx)
                if (wk.isNotBlank()) weatherInfo += "\n일주일 예보:\n" + wk
            }
        }

        // 5. 메시지 읽기
        if (readRe.containsMatchIn(q) && !replyStrong.containsMatchIn(q)) return readMessages(ctx, q)

        // 6. 일정 물어보기
        if (schedWord.containsMatchIn(q) && schedAsk.containsMatchIn(q) && !asksAdd && !Regex("언제|요일|주말|글피|다음|담주|[0-9]+ ?(일|월)").containsMatchIn(q)) {
            return when {
                q.contains("모레") -> sayEvents("모레", Cal.between(ctx, startOfDay(2), startOfDay(3)), false)
                q.contains("내일") -> sayEvents("내일", Cal.between(ctx, startOfDay(1), startOfDay(2)), false)
                q.contains("이번 주") || q.contains("이번주") || q.contains("일주일") -> sayEvents("앞으로 일주일", Cal.between(ctx, now, startOfDay(7)), true)
                q.contains("오늘") -> sayEvents("오늘 남은", Cal.between(ctx, now, startOfDay(1)), false)
                else -> sayEvents("오늘과 내일", Cal.between(ctx, now, startOfDay(2)), true)
            }
        }

        // 휴대폰 직접 움직이기 (알람, 음악, 길 안내, 전화, 앱 열기 등)
        if (!asksReply0 && !asksAdd) device(ctx, q)?.let { return it }

        // 7. 말로 일정 넣기
        if (asksAdd) {
            if (Regex("바꿔|고쳐|수정|변경").containsMatchIn(q)) return "지금은 고칠 수 있는 대기 중인 일정이 없어요."
            if (pr.apiKey.isBlank()) return fail(NoKeyException())
            val e = Detector.fromSpeech(ctx, q) ?: return "일정을 알아듣지 못했어요. 날짜와 시간을 넣어서 다시 말해 주세요."
            val over = if (e.allDay) emptyList() else Cal.overlaps(ctx, e.start, e.end)
            // 여기부터는 되돌릴 수 없다. 일정을 알아듣는 동안 사용자가 취소했으면(다시 말하기 등) 저장하지 않는다.
            if (!Actions.beginSave()) return "일정 저장을 취소했어요."
            Store.putEv(ctx, e)
            if (!ActionReceiver.save(ctx, e)) return "저장하지 못했어요. 캘린더 권한을 확인해 주세요."
            Store.log(ctx, "📅 말로 저장: " + e.title + " " + Fmt.when_(e.start, e.allDay))
            return "${Fmt.when_(e.start, e.allDay)}, ${e.title}" + (if (e.location.isNotBlank()) ", 장소는 ${e.location}" else "") + " 로 저장했어요." +
                (if (over.isNotEmpty()) " 그런데 그 시간에 ${over[0].title} 일정이 겹쳐요." else "")
        }

        // 8. 답장 보내기
        if (asksReply) {
            val r = autoSend(ctx, q, makeDraft(ctx, q, null))
            if (r != null) return r
            if (replyStrong.containsMatchIn(q) && Regex("^(답장|보내|전해)").containsMatchIn(q)) {
                return "누구에게 뭐라고 보낼지 함께 말해 주세요. 예를 들어, 민수한테 10분 늦는다고 해 줘, 라고요."
            }
            // 보내기 부탁인데 초안을 못 만들었으면, AI가 보낸 척하지 않게 여기서 끝낸다
            if (replyStrong.containsMatchIn(q)) return "보낼 메시지를 만들지 못했어요. 누구에게 뭐라고 보낼지 다시 말해 주세요. 예를 들어, 민수한테 10분 늦는다고 카톡 보내 줘, 라고요."
        }

        // 9. 그 밖의 질문은 AI에게
        val info = StringBuilder()
        info.append("현재 시각: ").append(Fmt.now()).append("\n")
        if (weatherInfo.isNotBlank()) info.append("날씨:\n").append(weatherInfo).append("\n")
        if (Regex("일정|약속|스케줄|오늘 뭐|내일 뭐|언제|예약|비어|시간 ?돼|한가").containsMatchIn(q)) {
            info.append("앞으로 14일 일정:\n").append(scheduleText(ctx, 0, 14)).append("\n")
        }
        if (Regex("카톡|문자|메시지|연락|누가|뭐래|뭐라고|뭐라는|답장|전화|요약|정리|방에서|톡방").containsMatchIn(q)) {
            val ms = Store.recent(ctx, 40)
            if (ms.isNotEmpty()) {
                info.append("최근 메시지(오래된 순):\n")
                for (m in ms) info.append("[${Fmt.dayLabel(m.time)} ${Fmt.clock(m.time)}] ${m.app} ${m.room} / ${m.sender}: ${m.text.take(120)}\n")
            }
        }
        if (p != null) info.append("저장 대기 중인 일정: ${p.title} ${Fmt.when_(p.start, p.allDay)}\n")

        val turns = ArrayList<Gemini.Turn>()
        turns.addAll(history.takeLast(8))
        turns.add(Gemini.Turn("user", "[참고 정보]\n$info\n[사용자 말]\n$q"))
        return try {
            val a = Gemini.generate(ctx, turns, SYS.replace("%NAME%", pr.lunaName)).replace("*", "").replace("#", "").trim()
            if (a.isBlank()) "대답을 만들지 못했어요. 다시 물어봐 주세요."
            else if (fakeDone(q, a)) "그건 제가 아직 못 하는 일이에요."
            else {
                history.add(Gemini.Turn("user", q))
                history.add(Gemini.Turn("model", a))
                while (history.size > 20) history.removeAt(0)
                a
            }
        } catch (e: Exception) {
            if (weatherInfo.isNotBlank()) weatherInfo.substringBefore("\n") else fail(e)
        }
    }
}
