package com.luna.app

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.Toast

class SettingsActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private var sv: ScrollView? = null
    private val tones = listOf(
        Triple("비서톤", 1.05f, 1.0f), Triple("아나운서", 1.0f, 0.95f), Triple("따뜻하게", 0.95f, 1.05f),
        Triple("차분하게", 0.9f, 0.9f), Triple("상큼하게", 1.1f, 1.15f), Triple("또박또박", 0.85f, 1.0f), Triple("빠르게", 1.3f, 1.0f)
    )
    private val sample = "안녕하세요. 오후 7시에 강남역 약속이 있어요. 저장할까요?"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Speaker.init(this)
        Speaker.onReady = { if (currentFocus !is android.widget.EditText) render() }
        Speaker.onError = { toast(it + " · 휴대폰 목소리로 대신 말해요") }
        render()
    }

    override fun onDestroy() {
        Speaker.onReady = null
        Speaker.onError = null
        super.onDestroy()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun LinearLayout.input(hint: String, value: String, secret: Boolean = false, multi: Boolean = false): EditText {
        val e = EditText(context)
        e.hint = hint
        e.setText(value)
        e.setTextColor(C.TEXT)
        e.setHintTextColor(C.DIM)
        e.textSize = 15f
        if (multi) {
            e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            e.setSingleLine(false)
            e.minLines = 4
            e.gravity = android.view.Gravity.TOP
        } else {
            e.setSingleLine(true)
            e.inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
        }
        val bg = GradientDrawable()
        bg.cornerRadius = context.dp(10).toFloat()
        bg.setColor(C.BG)
        e.background = bg
        e.setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = context.dp(6)
        addView(e, lp)
        return e
    }

    private fun LinearLayout.toggle(text: String, value: Boolean, onChange: (Boolean) -> Unit) {
        val s = Switch(context)
        s.text = text
        s.textSize = 15f
        s.setTextColor(C.TEXT)
        s.isChecked = value
        s.setPadding(0, context.dp(8), 0, context.dp(8))
        s.setOnCheckedChangeListener { _, v -> onChange(v) }
        addView(s)
    }

    private fun LinearLayout.slider(value: Float, onChange: (Float) -> Unit) {
        val sb = SeekBar(context)
        sb.max = 150
        sb.progress = ((value - 0.5f) * 100).toInt().coerceIn(0, 150)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                onChange(0.5f + (seekBar?.progress ?: 50) / 100f)
                Speaker.say(sample)
            }
        })
        addView(sb)
    }

    /** 화면을 다시 그리되 보던 위치는 그대로 둔다. */
    private fun render() {
        val y = sv?.scrollY ?: 0
        val v = build()
        sv = v
        if (y > 0) v.post { v.scrollTo(0, y) }
    }

    private fun LinearLayout.chips(items: List<String>, onRemove: (String) -> Unit) {
        for (it in items) btn("✕  $it  (누르면 삭제)") { onRemove(it); render() }
    }

    private fun build(): ScrollView {
        val pr = Prefs(this)
        return screen {
            label("⚙️ 설정", 28f, C.TEXT, true)

            card {
                label("내 비서", 18f, C.GOLD, true)
                label("비서 이름 (화면과 말할 때 쓰는 이름)", 13f, C.DIM)
                val name = input("루나", pr.lunaName)
                btn("비서 이름 저장", true) { pr.lunaName = name.text.toString(); toast("저장했어요") }
            }

            card {
                label("나를 부르는 이름", 18f, C.GOLD, true)
                label("단톡에서 이 이름이 나오면 알려 줘요. 여러 개 넣을 수 있어요. '동균'을 넣으면 '김동균', '@동균'도 같이 잡혀요. 별명이 있으면 따로 추가하세요.", 13f, C.DIM)
                val names = pr.nameList()
                if (names.isEmpty()) label("아직 없어요.", 14f, C.DIM)
                chips(names) { pr.removeName(it) }
                val me = input("예: 동균", "")
                btn("＋ 이름 추가", true) {
                    val t = me.text.toString().trim().removePrefix("@")
                    if (t.length < 2) toast("두 글자 이상 적어 주세요") else { pr.addName(t); toast("추가했어요"); render() }
                }
            }

            card {
                label("카톡방 · 사람 등록", 18f, C.GOLD, true)
                label("방마다 내가 부르는 이름, 답장 말투, 중요 여부를 정해요. 방 이름은 일부만 적어도 돼요 (예: '김윤지'라고 적으면 '(SCAU)김윤지' 방에 적용).", 13f, C.DIM)
                val rooms = pr.rooms()
                if (rooms.isEmpty()) label("아직 등록한 방이 없어요.", 14f, C.DIM)
                for (r in rooms) {
                    label("💬 " + r.key, 16f, C.TEXT, true)
                    label("부르는 이름: " + r.alias.ifBlank { "없음" } + (if (r.phone.isNotBlank()) " · 전화 " + r.phone else ""), 13f, C.DIM)
                    btn("말투: " + r.toneName() + "  (누르면 바뀜)") {
                        val next = when (r.tone) { "auto" -> "banmal"; "banmal" -> "jondaet"; "jondaet" -> "formal"; else -> "auto" }
                        pr.putRoom(r.key, tone = next); render()
                    }
                    btn((if (r.important) "⭐ 중요한 방 (바로 팝업)" else "☆ 보통 방") + "  (누르면 바뀜)") { pr.putRoom(r.key, important = !r.important); render() }
                    btn("✕  " + r.key + " 등록 삭제") { pr.removeRoom(r.key); render() }
                }

                label("새로 등록", 15f, C.TEXT, true)
                val rk = input("방 이름 (일부만 적어도 됨)", "")
                val ra = input("내가 부르는 이름 (쉼표로 여러 개, 예: 윤지, 김윤지)", "")
                val rp = input("전화번호 (선택 · 비워 두면 연락처에서 찾아요)", "")
                btn("＋ 등록", true) {
                    val k = rk.text.toString().trim()
                    if (k.length < 2) toast("방 이름을 두 글자 이상 적어 주세요") else { pr.putRoom(k, alias = ra.text.toString(), phone = rp.text.toString()); toast("등록했어요. 말투는 위에서 눌러서 바꾸세요"); render() }
                }

                val seen = Store.recent(this@SettingsActivity, 1000).filter { it.app != "전화" && it.app != "메일" }.reversed().map { it.room }.distinct().filter { n -> rooms.none { it.matches(n) } }.take(20)
                if (seen.isNotEmpty()) label("최근에 메시지가 온 방에서 고르기 (누르면 등록)", 15f, C.TEXT, true)
                for (r in seen) btn("＋  $r") { pr.putRoom(r); render() }

                label("한꺼번에 등록 (한 줄에 하나씩: 방 이름 / 부르는 이름 / 말투 / 중요 / 전화번호)", 15f, C.TEXT, true)
                label("예: 김윤지 / 윤지 / 존댓말 / 중요 / 01012345678  (뒤쪽은 비워도 돼요)", 13f, C.DIM)
                val bulk = input("여기에 붙여넣기", "", false, true)
                btn("한꺼번에 등록", true) {
                    var n = 0
                    for (line in bulk.text.toString().split("\n")) {
                        val parts = line.split("/").map { it.trim() }
                        val k = parts.getOrNull(0) ?: ""
                        if (k.length < 2) continue
                        pr.putRoom(k, alias = parts.getOrNull(1) ?: "", tone = pr.toneCode(parts.getOrNull(2) ?: ""), important = (parts.getOrNull(3) ?: "").contains("중요"), phone = parts.getOrNull(4) ?: "")
                        n++
                    }
                    toast(if (n > 0) "${n}개 등록했어요" else "등록할 줄이 없어요"); render()
                }
            }

            card {
                label("Gemini 키 (질문 답변 · 일정 감지)", 18f, C.GOLD, true)
                label("aistudio.google.com 에서 무료로 받은 키를 붙여넣어 주세요. 키는 이 휴대폰 안에만 저장돼요.", 13f, C.DIM)
                val key = input("키 붙여넣기", pr.apiKey, true)
                label("모델 이름 (그대로 두세요. 막히면 다른 모델로 자동으로 넘어가요)", 13f, C.DIM)
                val model = input(Prefs.DEFAULT_MODEL, pr.model)
                btn("저장하고 테스트", true) {
                    pr.apiKey = key.text.toString()
                    pr.model = model.text.toString().ifBlank { Prefs.DEFAULT_MODEL }
                    toast("테스트 중이에요…")
                    Thread {
                        val r = try {
                            Gemini.generate(applicationContext, listOf(Gemini.Turn("user", "한 문장으로 인사해 줘")), "너는 비서다. 한국어로 짧게 말한다.")
                        } catch (e: NoKeyException) { "키가 비어 있어요" } catch (e: Exception) { "실패: " + (if (Gemini.badKey(e.message ?: "")) "키가 맞지 않아요. " else "") + (e.message ?: "").replace(Regex("\\s+"), " ").take(220) }
                        main.post { Toast.makeText(this@SettingsActivity, r, Toast.LENGTH_LONG).show(); if (!r.startsWith("실패") && !r.startsWith("키가")) Speaker.say(r) }
                    }.start()
                }
            }

            card {
                label("목소리", 18f, C.GOLD, true)
                val azure = pr.voiceKind == "azure" && pr.azureKey.isNotBlank()
                label("지금 목소리: " + (if (azure) "온라인 · " + (Speaker.AZURE_VOICES.firstOrNull { it.first == pr.azureVoice }?.second ?: pr.azureVoice) else "휴대폰 목소리"), 14f, C.TEXT)

                label("말투 (누르면 바로 들려요)", 15f, C.TEXT, true)
                for (t in tones) {
                    val on = Math.abs(pr.rate - t.second) < 0.01f && Math.abs(pr.pitch - t.third) < 0.01f
                    btn((if (on) "✓ " else "") + t.first) { pr.rate = t.second; pr.pitch = t.third; Speaker.say(sample); render() }
                }
                label("속도 직접 맞추기", 13f, C.DIM)
                slider(pr.rate) { pr.rate = it }
                label("높이 직접 맞추기", 13f, C.DIM)
                slider(pr.pitch) { pr.pitch = it }
                btn("▶ 미리 듣기") { Speaker.say(sample) }

                label("휴대폰 목소리 (무료 · 평생 · 인터넷 없어도 됨)", 15f, C.TEXT, true)
                val engines = Speaker.engines()
                if (engines.isEmpty()) label("불러오는 중이에요…", 13f, C.DIM)
                if (engines.size > 1) for (en in engines) {
                    val on = pr.ttsEngine == en.name
                    btn((if (on) "✓ " else "") + "엔진: " + en.label) {
                        pr.ttsEngine = en.name
                        pr.ttsVoice = ""
                        pr.voiceKind = "phone"
                        Speaker.reset(this@SettingsActivity)
                        toast("엔진을 바꿨어요")
                    }
                }
                val voices = Speaker.voices()
                if (voices.isEmpty()) label("이 엔진에서 고를 수 있는 한국어 목소리가 없어요. 휴대폰 설정 → 일반 → 글자 읽어주기에서 목소리를 내려받을 수 있어요.", 13f, C.DIM)
                var idx = 1
                for (v in voices) {
                    val on = !azure && pr.ttsVoice == v.name
                    val tag = if (v.isNetworkConnectionRequired) "인터넷" else "휴대폰 안"
                    btn((if (on) "✓ " else "") + "목소리 " + idx + " · " + tag) {
                        pr.ttsVoice = v.name
                        pr.voiceKind = "phone"
                        Speaker.say(sample)
                        render()
                    }
                    idx++
                }

                label("온라인 목소리 (선택 사항 · 선희 · 인준 등 9개)", 15f, C.TEXT, true)
                label("마이크로소프트 Azure 음성 키가 있으면 쓸 수 있어요 (매달 50만 글자 무료). 키가 없거나 인터넷이 안 되면 휴대폰 목소리로 대신 말해요.", 13f, C.DIM)
                val ak = input("Azure 음성 키", pr.azureKey, true)
                val ar = input("지역 (예: koreacentral)", pr.azureRegion)
                btn("온라인 목소리 키 저장", true) { pr.azureKey = ak.text.toString(); pr.azureRegion = ar.text.toString(); toast("저장했어요"); render() }
                if (pr.azureKey.isNotBlank()) {
                    for (av in Speaker.AZURE_VOICES) {
                        val on = azure && pr.azureVoice == av.first
                        btn((if (on) "✓ " else "") + av.second) {
                            pr.azureVoice = av.first
                            pr.voiceKind = "azure"
                            Speaker.say(sample)
                            render()
                        }
                    }
                }
            }

            card {
                label("알람 · 말 끊기", 18f, C.GOLD, true)
                toggle("알람을 시계 앱에도 등록하기", pr.clockAlarm) { pr.clockAlarm = it }
                label("꺼 두면 루나가 직접 울리고, 화면이 꺼져 있어도 말로 맞추고 지울 수 있어요. 켜면 삼성 시계 앱 목록에도 들어가지만, 잠금을 풀어야 등록되고 지울 때는 시계 앱에서 직접 꺼야 해요.", 13f, C.DIM)
                toggle("말하는 중에 “그만” 듣기", pr.bargeIn) { pr.bargeIn = it }
                label("루나가 말하는 도중에 “그만”, “멈춰”라고 하면 말을 멈춰요. 화면의 대답 글을 눌러도 멈춰요.", 13f, C.DIM)
                toggle("노래가 나올 때도 부르는 말 듣기", pr.wakeOnMusic) { pr.wakeOnMusic = it }
                label("노래나 영상 소리가 크면 잘 못 알아들을 수 있어요. 노래가 자꾸 끊기면 꺼 주세요.", 13f, C.DIM)
                toggle("메시지를 보내기 전에 물어보기", pr.sendAsk) { pr.sendAsk = it }
                label("꺼 두면 “누구한테 뭐라고 보내 줘”라고 했을 때 묻지 않고 바로 보내요. 잘못 알아들은 말이 그대로 갈 수 있어요.", 13f, C.DIM)
            }

            card {
                label("집 · 회사 주소", 18f, C.GOLD, true)
                label("“집으로 가자”, “회사로 안내해 줘”에 쓰여요. 도로명 주소나 건물 이름을 적어 주세요. 이 휴대폰 안에만 저장돼요.", 14f, C.TEXT)
                val home = input("집 주소", pr.homeAddr)
                val work = input("회사 주소", pr.workAddr)
                btn("주소 저장", true) { pr.homeAddr = home.text.toString(); pr.workAddr = work.text.toString(); toast("저장했어요") }
            }

            if (WakeService.ENABLED) card {
                label("“헤이 " + pr.lunaName + "” 로 부르기 (시험 기능)", 18f, C.GOLD, true)
                label("켜 두면 화면이 꺼져 있거나 잠겨 있어도 “헤이 " + pr.lunaName + "” 라고 부르면 듣기 시작해요.", 14f, C.TEXT)
                toggle("“헤이 " + pr.lunaName + "” 듣기", pr.wakeOn) {
                    pr.wakeOn = it
                    if (it && !WakeService.micOk(this@SettingsActivity)) toast("루나 첫 화면에서 마이크 권한을 먼저 허용해 주세요")
                    WakeService.sync(this@SettingsActivity)
                    main.postDelayed({ render() }, 600)
                }
                if (pr.wakeOn) label(if (WakeService.running) "✅ 듣는 중이에요" else "⚠️ 아직 켜지지 않았어요", 14f, C.TEXT)
                if (pr.wakeOn && !(getSystemService(POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(packageName))
                    label("⚠️ 루나 첫 화면에서 '배터리 제한 없음'을 켜야 화면이 꺼진 뒤에도 계속 들어요.", 13f, C.DIM)
                if (pr.wakeOn && android.os.Build.VERSION.SDK_INT >= 34) {
                    val nmgr = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
                    if (!nmgr.canUseFullScreenIntent()) {
                        label("⚠️ 잠금 화면에서 바로 뜨려면 '전체 화면 알림'을 허용해야 해요.", 13f, C.DIM)
                        btn("전체 화면 알림 허용하러 가기") {
                            try { startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, android.net.Uri.parse("package:$packageName"))) } catch (e: Exception) { toast("설정 화면을 열지 못했어요") }
                        }
                    }
                }
                if (WakeService.overlayDeclared(this@SettingsActivity)) {
                    val ov = WakeService.overlayOk(this@SettingsActivity)
                    label((if (ov) "✅" else "⚠️") + " 다른 앱 위에 표시" + (if (ov) " 허용됨 (길 안내·전화가 바로 열려요)" else " 꺼짐 (길 안내·전화는 알림을 눌러야 열려요)"), 14f, C.TEXT)
                    if (!ov) btn("바로 열리게 허용하러 가기") {
                        try { startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName"))) } catch (e: Exception) { toast("설정 화면을 열지 못했어요") }
                    }
                }
                label("알아 두세요\n· 마이크를 계속 켜 두기 때문에 배터리를 평소보다 더 써요.\n· 화면이 꺼져 있거나 잠겨 있으면 듣기 화면이 바로 열려요.\n· 휴대폰을 쓰는 중에 부르면 “띵” 소리가 나고, 화면 없이 바로 듣고 말로 대답해요. 다른 앱을 여는 일(길 안내, 전화)은 위의 '다른 앱 위에 표시'를 허용하면 바로 열리고, 아니면 알림을 한 번 눌러야 해요.\n· 휴대폰을 껐다 켜면 알림을 한 번 눌러야 다시 켜져요.\n· 음악이나 영상이 나오는 동안, 통화 중에는 듣지 않아요.\n· 들은 내용은 부르는 말인지 확인만 하고 저장하지 않아요.", 13f, C.DIM)
            }

            card {
                label("알림과 감지", 18f, C.GOLD, true)
                toggle("카톡 · 문자에서 일정 자동 감지", pr.detectOn) { pr.detectOn = it }
                toggle("약속 1시간 전 알림", pr.remindOn) { pr.remindOn = it }
                toggle("급한 연락은 무음이어도 소리로 알림", pr.urgentOn) { pr.urgentOn = it }
                toggle("사기 의심 문자 경고", pr.smishOn) { pr.smishOn = it }
                toggle("'(광고)' 알림은 자동으로 지우기", pr.adCleanOn) { pr.adCleanOn = it }
                label("광고 알림을 지우면 알림 기록에 무엇을 지웠는지 남아요.", 13f, C.DIM)
            }

            card {
                label("집 컴퓨터 켜기", 18f, C.GOLD, true)
                label("“컴퓨터 켜 줘”라고 하면 집 와이파이 안에서 컴퓨터를 켜요. 컴퓨터의 랜카드 주소(MAC)를 적어 주세요. ipTIME 관리 화면(192.168.0.1)의 '고급 설정 → 특수기능 → WOL 기능'에서 볼 수 있어요. 컴퓨터 쪽에서도 WOL 기능이 켜져 있어야 해요.", 13f, C.DIM)
                val mac = input("예: AA:BB:CC:DD:EE:FF", pr.pcMac)
                btn("컴퓨터 주소 저장", true) {
                    val v = mac.text.toString().trim()
                    if (v.isNotEmpty() && v.replace(Regex("[^0-9A-Fa-f]"), "").length != 12) toast("주소는 영문과 숫자 12자리예요")
                    else { pr.pcMac = v; toast("저장했어요") }
                }
                btn("지금 켜기 신호 보내 보기") { Thread { val r = Actions.wakePc(applicationContext); main.post { toast(r) } }.start() }
            }

            card {
                label("브리핑", 18f, C.GOLD, true)
                toggle("아침 브리핑", pr.morningOn) { pr.morningOn = it; Alarms.scheduleBriefings(this@SettingsActivity) }
                val mt = input("07:30", pr.morningTime)
                toggle("저녁 마무리 브리핑", pr.eveningOn) { pr.eveningOn = it; Alarms.scheduleBriefings(this@SettingsActivity) }
                val et = input("21:30", pr.eveningTime)
                btn("브리핑 시간 저장", true) {
                    pr.morningTime = mt.text.toString(); pr.eveningTime = et.text.toString()
                    Alarms.scheduleBriefings(this@SettingsActivity); toast("저장했어요")
                }
                label("시간은 24시간 형식으로 적어 주세요. 예: 07:30, 21:30", 13f, C.DIM)
            }

            btn("닫기") { finish() }
        }
    }
}
