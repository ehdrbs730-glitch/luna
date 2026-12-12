package com.luna.app

import android.content.Context
import org.json.JSONObject

object Detector {
    private val dateTok = Regex("내일|모레|글피|오늘|이번 ?주|다음 ?주|담주|[월화수목금토일]요일|주말|[0-9]{1,2} ?월 ?[0-9]{1,2} ?일|[0-9]{1,2}/[0-9]{1,2}|[0-9]{1,2} ?일(에| |$)")
    private val timeTok = Regex("[0-9]{1,2} ?시|[0-9]{1,2}:[0-9]{2}|오전|오후|아침|점심|저녁|[한두세네] ?시|(다섯|여섯|일곱|여덟|아홉|열|열한|열두) ?시")
    private val apptTok = Regex("예약|약속|일정|미팅|회의|만나|보자|봐요|볼까|봅시다|뵙|봬|모임|진료|방문|취소|변경|미뤄|당겨|연기|픽업|배송|도착")
    private val recent = ArrayList<Long>()

    /** 일정일 가능성이 있는 글만 AI에게 보낸다 (무료 사용량을 아끼기 위해). */
    fun maybe(text: String): Boolean {
        if (text.length !in 4..600 || text.contains("(광고)")) return false
        val d = dateTok.containsMatchIn(text)
        val t = timeTok.containsMatchIn(text)
        val a = apptTok.containsMatchIn(text)
        return (d && (t || a)) || (t && a)
    }

    fun hasDate(text: String) = dateTok.containsMatchIn(text) || timeTok.containsMatchIn(text)

    /** 한 시간에 60번까지만 분석한다. 단톡이 몰려도 질문 답변용 사용량이 남도록. */
    @Synchronized
    private fun allow(): Boolean {
        val now = System.currentTimeMillis()
        recent.removeAll { now - it > 3600_000L }
        if (recent.size >= 60) return false
        recent.add(now)
        return true
    }

    private const val FORMAT = """{"is_event":true|false,"action":"new|change|cancel","title":"일정 제목","who":"함께하는 사람","what":"무엇을 하는지","start":"yyyy-MM-ddTHH:mm","end":"yyyy-MM-ddTHH:mm","all_day":true|false,"location":"장소","prep":"준비물이나 참고할 점","confidence":0.0~1.0}"""

    private const val SYS = """너는 메시지에서 일정을 뽑아내는 도구다. 반드시 JSON 하나만 출력한다.
형식: $FORMAT
규칙:
- 구체적인 날짜나 시간이 있는 약속, 예약, 모임, 회의, 방문, 배송 예정 등만 is_event=true.
- 단순 안부, 광고, 과거 이야기, 날짜가 불분명한 말은 is_event=false.
- '내일', '모레', '다음 주 화요일' 같은 표현은 현재 시각 기준으로 실제 날짜로 바꾼다.
- 시간이 없고 날짜만 있으면 all_day=true, start는 그 날짜의 00:00.
- '7시'처럼 오전/오후가 없으면 맥락상 자연스러운 쪽으로 정한다. 아침/오전이라는 말이 있으면 오전, 그 밖의 약속은 보통 오후.
- who: 보낸 사람이 약속 상대이면 보낸 사람 이름을 쓴다. 단체방이면 방 이름을 쓴다. 병원이나 가게 예약이면 그 이름을 쓴다. 이름 앞의 (회사명) 같은 머리말은 뺀다.
- what: 식사, 저녁 식사, 회의, 진료, 미용실, 만남 등 메시지에서 알 수 있는 만큼만. 모르면 '만남'.
- title: 'who와 what' 형식으로 짧게. 예: '김윤지와 아침 약속', '민수와 저녁 식사', '치과 진료 예약'. '강남 모임'처럼 장소만으로 짓지 않는다.
- location: 메시지에 나온 가장 자세한 표현 그대로. 예: '강남역 2번 출구'. 없으면 빈 문자열.
- end: 메시지에 끝나는 시간이 있으면 그대로. 없으면 식사는 2시간, 회의/진료/미용은 1시간, 그 밖에는 1시간 뒤로 정한다.
- prep: 준비물, 예약 번호, 주의 사항 등이 있으면 적고 없으면 빈 문자열.
- 취소 내용이면 action=cancel, 시간/장소 변경이면 action=change."""

    private fun toEv(o: JSONObject, id: String, source: String, origin: String): Store.Ev? {
        val start = Fmt.parse(o.optString("start")) ?: return null
        val allDay = o.optBoolean("all_day", false)
        var end = Fmt.parse(o.optString("end")) ?: 0L
        if (end <= start) end = if (allDay) start + 24 * 3600_000L else start + 3600_000L
        return Store.Ev(
            id,
            Gemini.str(o, "title").ifBlank { "일정" },
            start, end, allDay,
            Gemini.str(o, "location"),
            Gemini.str(o, "action").ifBlank { "new" },
            source, "pending",
            Gemini.str(o, "who"), Gemini.str(o, "what"), Gemini.str(o, "prep"), origin
        )
    }

    fun analyze(ctx: Context, m: Store.Msg) {
        if (!allow()) { Store.log(ctx, "– 한 시간 분석 한도(60번)라 건너뜀"); return }
        val t0 = System.currentTimeMillis()
        val prompt = "현재 시각: ${Fmt.now()}\n앱: ${m.app}\n대화방: ${m.room}\n보낸 사람: ${m.sender}\n메시지: ${m.text}"
        val raw = try {
            Gemini.generate(ctx, listOf(Gemini.Turn("user", prompt)), SYS, json = true)
        } catch (e: Exception) {
            Store.log(ctx, "❌ 일정 분석 실패: " + (e.message ?: "").take(60))
            return
        }
        val o = Gemini.jsonOf(raw)
        if (o == null) { Store.log(ctx, "❌ 일정 분석 결과를 읽지 못함"); return }
        if (!o.optBoolean("is_event", false) || o.optDouble("confidence", 0.0) < 0.6) {
            Store.log(ctx, "– 일정 아님: " + m.text.take(30))
            return
        }
        val origin = m.app + " · " + (if (m.room != m.sender) m.room + " · " else "") + m.sender + " · " + Fmt.dayLabel(m.time) + " " + Fmt.time(m.time)
        val e = toEv(o, System.currentTimeMillis().toString(), "${m.sender}: ${m.text}".take(300), origin)
        if (e == null) { Store.log(ctx, "– 날짜를 알 수 없는 일정: " + m.text.take(30)); return }
        if (e.start < System.currentTimeMillis() - 3600_000L) { Store.log(ctx, "– 지난 일정이라 건너뜀"); return }
        if (e.action == "new") {
            val dup = Store.events(ctx).firstOrNull { it.start == e.start && it.allDay == e.allDay && (it.status == "saved" || it.status == "pending") && (it.who == e.who || it.title == e.title) }
            if (dup != null) { Store.log(ctx, "– 이미 알고 있는 일정: " + e.title); return }
        }
        Store.putEv(ctx, e)
        val overlap = if (e.action == "cancel" || e.allDay) emptyList() else Cal.overlaps(ctx, e.start, e.end)
        Notifier.askSave(ctx, e, overlap)
        val sec = (System.currentTimeMillis() - t0) / 100 / 10.0
        Store.log(ctx, "📅 일정 감지 (${sec}초): " + e.title + " " + Fmt.when_(e.start, e.allDay))
    }

    /** 대기 중인 일정을 말로 고친다. 예: "8시로 바꿔서 저장해", "장소는 강남역으로" */
    fun revise(ctx: Context, e: Store.Ev, instruction: String): Store.Ev? {
        val cur = JSONObject().put("title", e.title).put("who", e.who).put("what", e.what)
            .put("start", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", java.util.Locale.US).format(java.util.Date(e.start)))
            .put("end", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", java.util.Locale.US).format(java.util.Date(e.end)))
            .put("all_day", e.allDay).put("location", e.location).put("prep", e.prep)
        val sys = "너는 일정을 고치는 도구다. 현재 일정과 사용자의 수정 요청을 받아, 고친 일정을 JSON 하나로만 출력한다. 요청에 없는 항목은 그대로 둔다. 시작 시간이 바뀌면 길이를 유지해 end도 함께 옮긴다.\n형식: $FORMAT"
        val prompt = "현재 시각: ${Fmt.now()}\n현재 일정: $cur\n수정 요청: $instruction"
        val raw = try { Gemini.generate(ctx, listOf(Gemini.Turn("user", prompt)), sys, json = true) } catch (ex: Exception) { return null }
        val o = Gemini.jsonOf(raw) ?: return null
        if (!o.has("action")) o.put("action", e.action)
        return toEv(o, e.id, e.source, e.origin)
    }

    /** 사용자가 말로 부탁한 일정. 예: "내일 3시에 치과 예약 넣어 줘" */
    fun fromSpeech(ctx: Context, said: String): Store.Ev? {
        val sys = SYS + "\n- 이번 입력은 사용자가 비서에게 직접 말로 부탁한 일정이다. '넣어 줘', '추가해 줘' 같은 부탁 표현은 일정 내용이 아니다. who는 함께하는 사람이나 가는 곳이 있으면 적고 없으면 빈 문자열. 날짜나 시간을 알 수 없으면 is_event=false."
        val raw = try {
            Gemini.generate(ctx, listOf(Gemini.Turn("user", "현재 시각: ${Fmt.now()}\n사용자 말: $said")), sys, json = true)
        } catch (ex: Exception) { return null }
        val o = Gemini.jsonOf(raw) ?: return null
        if (!o.optBoolean("is_event", false)) return null
        o.put("action", "new")
        return toEv(o, System.currentTimeMillis().toString(), "내가 말로 부탁: $said".take(300), "루나에게 말로 부탁 · " + Fmt.dayLabel(System.currentTimeMillis()))
    }
}
