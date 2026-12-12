package com.luna.app

import android.content.Context
import android.content.Intent
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL

/** 운전 모드 · 주차 기억 · 근처 찾기 · 택배 · 뉴스 · 메일 */
object Extras {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("luna", Context.MODE_PRIVATE)
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** 해당하는 부탁이 아니면 null */
    fun handle(ctx: Context, q0: String): String? {
        val q = q0.replace(Regex("[.!?]+$"), "").trim()
        // "엄마한테 주차했다고 말해 줘"처럼 누구에게 전하는 말은 여기서 다루지 않는다
        if (Regex("(한테|에게|께) .*(다고|라고|냐고|자고)|(다고|라고|냐고|자고) .*(한테|에게|께)").containsMatchIn(q)) return null
        drive(ctx, q)?.let { return it }
        parking(ctx, q)?.let { return it }
        nearby(ctx, q)?.let { return it }
        delivery(ctx, q)?.let { return it }
        mail(ctx, q)?.let { return it }
        newsAsk(ctx, q)?.let { return it }
        return null
    }

    // ---------- 운전 모드: 새 메시지가 오면 소리 내어 읽어 준다 ----------

    fun driving(ctx: Context) = System.currentTimeMillis() < sp(ctx).getLong("driveUntil", 0L)

    private fun drive(ctx: Context, q: String): String? {
        val mode = Regex("운전 ?모드|드라이브 ?모드|주행 ?모드").containsMatchIn(q)
        val start = Regex("^(나 ?)?(이제 ?|지금 ?|지금부터 ?)?운전 ?(시작|할게|한다|할 ?거야|해( ?줘)?$|중이야|중$)").containsMatchIn(q)
        val end = Regex("^(나 ?)?(이제 ?)?운전 ?(끝|그만|다 ?했)").containsMatchIn(q)
        if (!mode && !start && !end) return null
        val isQ = Regex("켜졌|켜져|꺼졌|꺼져|상태|확인|(이야|야|니|인가|됐어|있어|있나)$").containsMatchIn(q)
        val cmd = Regex("(켜|꺼) ?(줘|주세요)").containsMatchIn(q) ||
            (Regex("해 ?(줘|주세요)").containsMatchIn(q) && !Regex("확인|상태|말해|알려").containsMatchIn(q))
        if (mode && isQ && !cmd) {
            return if (driving(ctx)) "운전 모드는 지금 켜져 있어요. 새 메시지가 오면 읽어 드려요." else "운전 모드는 지금 꺼져 있어요."
        }
        val on = Regex("켜 ?(줘|주세요|놔|둬)").containsMatchIn(q)
        val off = end || (mode && !on && Regex("꺼|끄|해제|종료|그만|끝").containsMatchIn(q))
        if (off) {
            sp(ctx).edit().putLong("driveUntil", 0L).apply()
            return "운전 모드를 껐어요."
        }
        sp(ctx).edit().putLong("driveUntil", System.currentTimeMillis() + 3 * 3600_000L).apply()
        return "운전 모드를 켰어요. 새 메시지가 오면 소리 내어 읽어 드릴게요. 단톡방은 중요한 방과 나를 부른 글만 읽어요. 세 시간쯤 뒤에 스스로 꺼져요. 조심히 운전하세요."
    }

    // 읽을 메시지를 차례대로 쌓아 두고 하나씩 읽는다 (동시에 여러 개가 와도 빠뜨리지 않게)
    private val pendingQ = ArrayDeque<String>()
    private var pumping = false
    private var waited = 0
    private var focus: AudioFocusRequest? = null
    /** 운전 모드가 메시지를 읽고 있는 중인지 */
    @Volatile var speaking = false

    /** 사용자가 루나를 불러서 읽던 것을 끊었을 때 */
    fun interrupted() { speaking = false }

    /** 알림 서비스가 새 메시지를 받았을 때 부른다. */
    fun onMessage(ctx0: Context, head: String, body: String, isGroup: Boolean, room: String) {
        val ctx = ctx0.applicationContext
        if (!driving(ctx)) return
        if (body.contains("(광고)") || body.contains("[광고]")) return
        if (isGroup) {
            // 단톡방은 중요한 방이거나 나를 부른 글일 때만 읽는다 (계속 떠들지 않게)
            val pr = Prefs(ctx)
            if (!pr.roomList().any { room.contains(it) } && !pr.nameList().any { body.contains(it) }) return
        }
        val text = "$head 메시지. " + body.replace(Regex("https?://\\S+"), "링크").take(140)
        main.post {
            if (pendingQ.size < 10) pendingQ.addLast(text)
            if (!pumping) { pumping = true; waited = 0; pump(ctx) }
        }
    }

    private fun release(ctx: Context) {
        speaking = false
        val f = focus ?: return
        focus = null
        try { (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(f) } catch (e: Exception) { }
    }

    private fun pump(ctx: Context) {
        try {
            if (!driving(ctx)) { pendingQ.clear(); pumping = false; release(ctx); return }
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val busy = ListenActivity.alive || Speaker.busy()
            if (!busy && (speaking || focus != null)) release(ctx)
            if (pendingQ.isEmpty()) { if (!busy) { pumping = false; return } }
            else if (!busy && am.mode == AudioManager.MODE_NORMAL) {
                // 목소리가 아직 준비되지 않았으면 준비될 때까지 기다린다 (최대 15초쯤)
                if (!Speaker.isReady() && waited < 10) { waited++; Speaker.init(ctx) }
                else {
                    waited = 0
                    // 음악이나 길 안내 소리를 잠깐 줄인다. 거절돼도 그냥 읽는다.
                    try {
                        val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).build()
                        am.requestAudioFocus(f); focus = f
                    } catch (e: Exception) { }
                    speaking = true
                    Speaker.init(ctx)
                    Speaker.say(pendingQ.removeFirst())
                    // 읽는 동안에는 운전 모드가 중간에 꺼지지 않게 조금 늘린다
                    val p = sp(ctx)
                    val min = System.currentTimeMillis() + 30 * 60_000L
                    if (p.getLong("driveUntil", 0L) < min) p.edit().putLong("driveUntil", min).apply()
                }
            }
        } catch (e: Exception) { }
        main.postDelayed({ pump(ctx) }, 1500)
    }

    // ---------- 주차 기억 ----------

    private fun parking(ctx: Context, q: String): String? {
        if (!Regex("주차|(^|\\s)(내 ?)?차 ?(를|는)? ?(어디|세웠|세워|댔)").containsMatchIn(q)) return null
        if (Regex("메모|적어|장 ?볼|할 ?일|주차장 ?(찾|어디|검색|안내)|근처|주변|길 ?안내|주차 ?(요금|비|권|금지|단속|딱지|공간|가능|돼|되|할 ?(수|데|곳))").containsMatchIn(q)) return null
        val p = sp(ctx)
        if (Regex("지워|삭제|잊어").containsMatchIn(q)) {
            p.edit().remove("parkAt").remove("parkNote").remove("parkArea").apply()
            return "주차 기록을 지웠어요."
        }
        val asksWhere = Regex("어디|어딨|몇 ?층").containsMatchIn(q)
        val save = !asksWhere && Regex("(기억해|저장해) ?(줘|둬|놔|주세요)").containsMatchIn(q)
        val ask = !save && (asksWhere || Regex("위치 ?(알려|가|는)|찾아|(곳|자리|데) ?(알려|말해)").containsMatchIn(q))
        if (ask) {
            val at = p.getLong("parkAt", 0L)
            if (at == 0L) return "기억해 둔 주차 위치가 없어요. 주차하고 나서, 주차했어 지하 2층, 처럼 말해 주세요."
            val note = p.getString("parkNote", "") ?: ""
            val area = p.getString("parkArea", "") ?: ""
            val days = (System.currentTimeMillis() - at) / 86_400_000L
            return Fmt.when_(at, false) + "에 주차하셨어요." + (if (area.isNotBlank()) " 위치는 $area 근처예요." else "") +
                (if (note.isNotBlank()) " $note, 라고 하셨어요." else " 층이나 자리는 따로 말씀 안 하셨어요.") + (if (days >= 2) " ${days}일 전 기록이에요." else "")
        }
        if (!save && !Regex("주차 ?(했|함|완료)|세웠|댔").containsMatchIn(q)) {
            // "주차 위치 기억해?"처럼 묻는 말일 수 있으면 저장하지 않고 알려 준다
            if (!Regex("기억|위치|자리|곳").containsMatchIn(q)) return null
            val at0 = p.getLong("parkAt", 0L)
            if (at0 == 0L) return "기억해 둔 주차 위치가 없어요. 주차하고 나서, 주차했어 지하 2층, 처럼 말해 주세요."
            val n0 = p.getString("parkNote", "") ?: ""
            return Fmt.when_(at0, false) + "에 주차하셨어요." + (if (n0.isNotBlank()) " $n0, 라고 하셨어요." else " 층이나 자리는 따로 말씀 안 하셨어요.")
        }
        var note = q.replace(Regex("(주차 ?위치|주차 ?자리|주차한 ?곳|주차장|주차) ?(완료했어|완료|했어요|했어|했다|함|는|은|를|을|에)?"), " ")
            .replace(Regex("(^|\\s)((내 ?)?차 ?(를|는)?|여기|지금|방금|나)(?=\\s|$)"), " ")
            .replace(Regex("(이라고|라고|으로|에다|에)? ?(기억해|저장해|세웠어|세웠다|댔어|적어)( ?줘| ?둬| ?놔)?"), " ")
            .replace(Regex("\\s+"), " ").trim().trim(',', ' ')
        if (note.length < 2) note = ""
        val area = Weather.areaName(ctx)
        p.edit().putLong("parkAt", System.currentTimeMillis()).putString("parkNote", note).putString("parkArea", area).apply()
        return "주차 위치를 기억했어요." + (if (area.isNotBlank()) " $area 근처," else "") + (if (note.isNotBlank()) " $note." else " 층이나 자리도 말해 주면 같이 기억할게요.") + " 나중에, 차 어디 있어, 라고 물어보세요."
    }

    // ---------- 근처 찾기 ----------

    private fun nearby(ctx: Context, q: String): String? {
        if (q.length > 30) return null
        if (Regex("근처에서|약속|일정|뭐가|무슨|날씨|비 ?와|눈 ?와|친구|사이|(가장|제일) ?가까운 ?(행성|별|나라|도시)|에서 ?가까운").containsMatchIn(q)) return null
        val m = Regex("(?:이 ?근처|근처|주변|가까운) ?(?:에 ?있는|에|의)? ?([가-힣A-Za-z0-9 ]{2,12}?) ?(?:좀 ?)?(?:찾아|검색|어디|어딨|알려|있어|있나|없어|없나|보여|추천|가자)").find(q) ?: return null
        val what = m.groupValues[1].replace(Regex("(을|를|이|가|은|는)$"), "").trim()
        if (what.length < 2 || Regex("메시지|카톡|사람|소식|뉴스").containsMatchIn(what)) return null
        // "강남역 근처 카페"처럼 기준이 되는 곳을 말했으면 같이 찾는다
        val pre = q.substring(0, m.range.first).trim().replace(Regex("(에서|의)$"), "").trim()
        val anchor = if (pre.length >= 2 && !Regex("^(이|여기|여기서|우리|내|지금|현재|제일|가장|혹시|그럼|(우리 ?|내 ?)?(집|회사|학교|사무실|본가|직장))( 위치)?$").matches(pre) && pre.length <= 12) pre else ""
        val term = if (anchor.isNotBlank()) "$anchor $what" else what
        val tmap = try { ctx.packageManager.getPackageInfo("com.skt.tmap.ku", 0); true } catch (e: Throwable) { false }
        val geo = "geo:0,0?q=" + Uri.encode(term)
        val i = if (tmap) Intent(Intent.ACTION_VIEW, Uri.parse("tmap://search?name=" + Uri.encode(term))).setPackage("com.skt.tmap.ku") else Intent(Intent.ACTION_VIEW, Uri.parse(geo))
        i.putExtra("luna_fallback", geo)
        Actions.launch = i
        return (if (anchor.isNotBlank()) "$anchor 근처 $what" else "근처 $what") + ", 찾아 볼게요. 목록에서 고르면 전화하거나 길 안내를 받을 수 있어요."
    }

    // ---------- 택배 ----------

    private val parcel = Regex("택배|배송|배달 ?(완료|예정|출발|시작)|도착 ?예정|운송장|집화")

    private fun delivery(ctx: Context, q: String): String? {
        if (!Regex("택배|배송|(주문한|시킨) ?(거|것|물건)").containsMatchIn(q)) return null
        if (!Regex("언제|왔|와 ?있|오(는|나|니|면|고 ?있)|올 ?(거|까)|도착|있어|있나|알려|확인|조회|정리|어디|현황|어떻게 ?됐|뭐 ?(와|왔|있)").containsMatchIn(q)) return null
        if (Regex("(이|가|란) ?뭐야|무슨 ?뜻|일정|예약|추가|넣어").containsMatchIn(q)) return null
        val now = System.currentTimeMillis()
        // 친구와 나눈 대화가 아니라, 택배사·쇼핑몰이 보낸 알림만 본다 (단톡방 제외)
        val ms = Store.recent(ctx, 600).filter { now - it.time < 5 * 86_400_000L && it.sender != "나" && it.app != "전화" && it.app != "메일" && it.room == it.sender && parcel.containsMatchIn(it.text) && !it.text.contains("(광고)") }
        if (ms.isEmpty()) return "최근 닷새 동안 택배나 배송 알림은 없었어요."
        val sb = StringBuilder("최근 택배 알림은 ${ms.size}개예요. ")
        for (m in ms.takeLast(4).reversed()) sb.append(Fmt.dayLabel(m.time)).append(" ").append(m.sender).append(". ").append(m.text.replace(Regex("https?://\\S+"), "").replace(Regex("\\s+"), " ").take(70)).append(". ")
        return sb.toString().trim()
    }

    // ---------- 메일 (알림으로 온 것만) ----------

    private fun mail(ctx: Context, q: String): String? {
        if (!Regex("(메일|편지함) ?(이|은|는|을|를|함|좀)? ?(새로 ?)?(온 ?거 ?)?(왔|와 ?있|읽어|있어|있나|알려|확인|요약|체크|봐|뭐 ?(왔|있))").containsMatchIn(q)) return null
        if (Regex("보내|써 ?줘|답장|주소|아이디|계정|비밀번호|비번|방법|하는 ?법|어떻게|앱").containsMatchIn(q)) return null
        val now = System.currentTimeMillis()
        val ms = Store.recent(ctx, 600).filter { it.app == "메일" && now - it.time < 24 * 3600_000L }
        if (ms.isEmpty()) return "최근 하루 동안 알림으로 온 메일은 없어요. 메일 앱의 알림이 켜져 있어야 제가 볼 수 있어요."
        val sb = StringBuilder("최근 하루 동안 메일이 ${ms.size}통 왔어요. ")
        for (m in ms.takeLast(5).reversed()) sb.append(m.sender).append(". ").append(m.text.replace(Regex("\\s+"), " ").take(80)).append(". ")
        return sb.toString().trim()
    }

    // ---------- 뉴스 ----------

    private fun newsAsk(ctx: Context, q: String): String? {
        if (!Regex("뉴스|헤드라인|속보").containsMatchIn(q)) return null
        // 뉴스에 나온 내용을 묻는 말, 영상을 틀어 달라는 말은 다른 곳에서 다룬다
        if (Regex("뉴스 ?(에서|에는|에|가|란|레터|앱)|던데|그게|가짜|틀어|재생|영상|유튜브|채널|보내|열어|켜 ?줘|실행").containsMatchIn(q)) return null
        val short = q.replace(" ", "").length <= 8
        if (!short && !Regex("알려|읽어|뭐|들려|말해|브리핑|있어|있나|요약|볼까|봐 ?줘|보여").containsMatchIn(q)) return null
        // "삼성전자 뉴스 알려 줘"처럼 주제를 말했으면 그 주제로 찾는다
        val topic = q.substringBefore("뉴스").replace(Regex("(?<![가-힣])(오늘의?|주요|최신|최근|지금|요즘|새로운|새|속보|간단히|간단하게|좀|그리고|그럼|그러면|다른|어제|이번 ?주|아침|저녁|나한테|나에게|우리|한번|혹시|헤드라인|무슨|어떤|중요한|날씨랑|날씨하고|날씨와|날씨)(에는|에도|에|엔|은|는|도)?(?![가-힣])"), " ").replace(Regex("\\s+"), " ").trim()
        val n = news(if (q.contains("날씨")) 3 else 5, if (topic.length in 2..15 && q.contains("뉴스")) topic else "")
        if (q.contains("날씨")) {
            val w = try { Weather.detail(ctx, 0) } catch (e: Throwable) { "" }
            return (if (w.isNotBlank()) "$w " else "") + n
        }
        return n
    }

    fun headlines(n: Int, timeout: Int = 5000, topic: String = ""): List<String> {
        val u = if (topic.isBlank()) "https://news.google.com/rss?hl=ko&gl=KR&ceid=KR:ko"
        else "https://news.google.com/rss/search?q=" + java.net.URLEncoder.encode(topic, "UTF-8") + "&hl=ko&gl=KR&ceid=KR:ko"
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = timeout
        c.readTimeout = timeout
        c.setRequestProperty("User-Agent", "Mozilla/5.0")
        val xml = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val out = ArrayList<String>()
        for (m in Regex("<item>.*?<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).findAll(xml)) {
            var t = m.groupValues[1].replace("<![CDATA[", "").replace("]]>", "")
                .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&apos;", "'")
            t = t.replace(Regex(" - [^-]{1,25}$"), "").replace(Regex("\\[[^\\]]{1,12}\\]"), "").trim()
            if (t.length >= 6) out.add(t)
            if (out.size >= n) break
        }
        return out
    }

    fun news(n: Int, topic: String = ""): String {
        return try {
            val h = headlines(n, 5000, topic)
            if (h.isEmpty()) (if (topic.isNotBlank()) "$topic 뉴스를 찾지 못했어요." else "뉴스를 가져오지 못했어요.")
            else (if (topic.isNotBlank()) "$topic 뉴스 ${h.size}가지예요. " else "지금 주요 뉴스 ${h.size}가지예요. ") + h.mapIndexed { i, t -> "${i + 1}. $t." }.joinToString(" ")
        } catch (e: Exception) { "뉴스를 가져오지 못했어요. 인터넷 연결을 확인해 주세요." }
    }
}
