package com.luna.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.widget.TextView

class ListenActivity : Activity() {
    private var sr: SpeechRecognizer? = null
    private lateinit var state: TextView
    private lateinit var heard: TextView
    private lateinit var answer: TextView
    private val main = Handler(Looper.getMainLooper())
    private var listening = false
    private var busy = false
    private var visible = false
    private var followUp = false
    private var silent = 0
    private var rounds = 0
    private var retries = 0
    private var waitingUnlock = false
    private var myDone: (() -> Unit)? = null

    private var pendingLaunch: Intent? = null

    companion object {
        /** 듣기 화면이 떠 있는 동안에는 '헤이 루나' 서비스가 마이크를 쓰지 않는다. */
        @Volatile private var top: ListenActivity? = null
        val alive: Boolean get() = top != null

        /** 알람이 울려야 할 때 듣기를 멈춘다 (마이크를 쓰는 중에는 알람 소리가 안 날 수 있다). */
        fun yieldMic() {
            val a = top ?: return
            a.main.post {
                try {
                    val was = a.listening
                    a.listening = false
                    a.barge = false
                    a.cancelReq()                 // 생각 중이던 대답도 버린다 (알람 소리 위에 말하지 않게)
                    Speaker.stopIf(a)
                    a.main.removeCallbacks(a.watchdog)
                    if (was) { try { a.sr?.cancel() } catch (e: Exception) { }; a.state.text = "알람이 울려서 듣기를 멈췄어요. 버튼을 누르면 다시 들어요" }
                } catch (e: Exception) { }
            }
        }
    }

    private fun quietIntent(i: Intent) =
        i.action == android.provider.AlarmClock.ACTION_SET_ALARM || i.action == android.provider.AlarmClock.ACTION_SET_TIMER

    private fun locked() = (getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager).isKeyguardLocked

    /** 실제로 다른 앱을 연다. 잠금이 풀려 있고 화면이 보일 때만 부른다. */
    private fun launchNow() {
        val i = pendingLaunch ?: return
        // 열기 직전에 한곳에서 확인한다: 같은 요청의 것인지, 화면이 살아 있는지
        if (pendingReq != req || isFinishing || isDestroyed) {
            pendingLaunch = null; waitingUnlock = false
            Store.log(applicationContext, "↩️ 오래된 앱 열기는 건너뜀")
            return
        }
        if (!visible) return          // 잠금 해제 화면에 가려진 동안에는 기다렸다가, 다시 보일 때(onStart) 연다
        pendingLaunch = null
        waitingUnlock = false
        val fb = i.getStringExtra("luna_fallback")
        i.removeExtra("luna_fallback")
        val what = (i.action ?: "").substringAfterLast('.') + " " + (i.dataString ?: i.`package` ?: "").take(60)
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i)
            Store.log(applicationContext, "↗️ 앱 열기 · $what")
        } catch (e: Exception) {
            var ok = false
            if (fb != null) ok = try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(fb)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (x: Exception) { false }
            if (!ok) android.widget.Toast.makeText(this, "열 수 있는 앱을 찾지 못했어요", android.widget.Toast.LENGTH_SHORT).show()
            Store.log(applicationContext, "⚠️ 앱 열기 실패 · $what" + (if (ok) " → 지도 앱으로 열었어요" else ""))
        }
        finish()
    }

    private fun go(i: Intent) {
        // 화면을 떠난 뒤에 끝난 대답이면 열지 않는다 (나중에 돌아왔을 때 뜬금없이 열리지 않게)
        if (!visible) { pendingLaunch = null; waitingUnlock = false; Store.log(applicationContext, "↩️ 화면을 떠나서 앱 열기를 건너뜀"); finish(); return }
        pendingLaunch = i
        pendingReq = req
        touch()
        if (quietIntent(i) || !locked()) { launchNow(); return }
        state.text = "🔒 지문이나 비밀번호로 잠금을 풀면 바로 열려요"
        waitingUnlock = true
        val g = req
        val km = getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager
        try {
            km.requestDismissKeyguard(this, object : android.app.KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() { main.post { if (!isFinishing && g == req) launchNow() } }
                // 풀지 못했으면 화면을 그대로 두고 기다린다. 나중에 풀면 그때 연다.
                override fun onDismissCancelled() { main.post { if (!isFinishing && g == req && pendingLaunch != null) state.text = "🔒 잠금을 풀면 열어 드릴게요" } }
                override fun onDismissError() { main.post { if (!isFinishing && g == req && pendingLaunch != null) { if (!locked()) launchNow() else state.text = "🔒 잠금을 풀면 열어 드릴게요" } } }
            })
        } catch (e: Exception) { state.text = "🔒 잠금을 풀면 열어 드릴게요" }
    }

    /** 사용자가 잠금을 풀었을 때 기다리던 앱을 연다. */
    private val unlockRx = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context?, x: Intent?) {
            main.postDelayed({ if (!isFinishing && pendingLaunch != null && visible && !locked()) launchNow() }, 200)
        }
    }

    // 방금 한 대답에 딸린 결과 (다 말한 뒤 열 화면, 닫을지). 요청 번호가 바뀌면 이전 대답은 버린다.
    private var afterLaunch: Intent? = null
    private var afterClose = false
    private var req = 0

    /** 진행 중인 요청을 무효로 한다. 늦게 도착하는 이전 대답은 번호가 달라서 버려지고, 새 말을 바로 받을 수 있게 된다. */
    private fun cancelReq() {
        req++
        busy = false
        afterLaunch = null
        afterClose = false
        Actions.dropDelete()      // 물어 둔 "모두 지울까요?"도 이 대화의 것이므로 함께 버린다
        Brain.dropPending()       // 물어 둔 "뭐라고 보낼까요?"와 보내려던 초안도 버린다
        // 기다리던 앱 열기(잠금 해제 대기 포함)도 이 요청의 것이므로 함께 버린다
        pendingLaunch = null
        waitingUnlock = false
        // 아직 저장을 시작하지 않은 이전 요청은 저장하지 못하게 막는다
        gate?.cancel()
        gate = null
    }
    private var gate: Actions.SaveGate? = null
    /** pendingLaunch를 만든 요청 번호. 번호가 다르면 오래된 것이라 열지 않는다. */
    private var pendingReq = -1

    // ----- 말하는 도중에 "그만"이라고 하면 멈추기 -----
    private var barge = false
    private var bargeTries = 0
    private var spokenNow = ""
    private fun hitStop(t: String) = WakeService.saidStop(t, spokenNow)

    private fun endBarge() {
        if (!barge) return
        barge = false
        listening = false
        try { sr?.cancel() } catch (e: Exception) { }
    }

    /** 말하기를 멈추고 다음 말을 기다린다 */
    private fun stopSpeaking() {
        cancelReq()
        endBarge()
        Speaker.stop()
        Extras.interrupted()
        afterLaunch = null; afterClose = false
        pendingLaunch = null; waitingUnlock = false
        state.text = "멈췄어요"
        touch()
        followUp = true; silent = 0
        main.postDelayed({ if (visible && !isFinishing && !listening && !busy && !Speaker.busy() && System.currentTimeMillis() >= WakeService.quietUntil) listen() }, 500)
    }

    private fun bargeLater(text: String) {
        spokenNow = text
        bargeTries = 0
        main.postDelayed({ bargeListen() }, 300)
    }

    private fun bargeListen() {
        if (isFinishing || !visible || busy || listening || !Speaker.busy() || bargeTries >= 25) return
        if (System.currentTimeMillis() < WakeService.quietUntil) return
        if (!Prefs(this).bargeIn) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        var r0 = sr
        if (r0 == null) {
            r0 = try { SpeechRecognizer.createSpeechRecognizer(this) } catch (e: Exception) { null }
            if (r0 == null) return
            sr = r0
            r0.setRecognitionListener(listener)
        }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        bargeTries++
        barge = true
        listening = true
        try { r0.startListening(i) } catch (e: Exception) { barge = false; listening = false; dropRecognizer() }
    }

    private val bye = Regex("^(그만|그만해|됐어|닫아|닫아 ?줘|끝|종료|고마워|고마워요|조용|조용히 ?해|나가)[.! ]*$")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        top = this
        WakeService.yieldMic()          // '헤이 루나'가 마이크를 쓰고 있으면 먼저 비키게 한다
        // 대화하는 동안 화면이 꺼지지 않게 한다 (꺼지면 듣기가 끊긴다). 45초 동안 아무 일 없으면 스스로 닫힌다.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        try { registerReceiver(unlockRx, android.content.IntentFilter(Intent.ACTION_USER_PRESENT)) } catch (e: Exception) { }
        Speaker.init(this)
        screen {
            gravity = Gravity.CENTER_HORIZONTAL
            label("🌙", 56f).gravity = Gravity.CENTER
            state = label("준비 중이에요", 22f, C.ACCENT, true)
            state.gravity = Gravity.CENTER
            heard = label("", 18f, C.DIM)
            heard.gravity = Gravity.CENTER
            answer = label("", 20f, C.TEXT)
            answer.gravity = Gravity.CENTER
            answer.setPadding(0, dp(16), 0, dp(24))
            answer.setOnClickListener { if (Speaker.busy()) stopSpeaking() }
            btn("🎙️ 다시 말하기", true) {
                cancelReq()               // 생각 중이던 대답은 버리고 바로 다시 듣는다
                endBarge()
                Speaker.stop()
                val was = listening
                listening = false
                if (was) try { sr?.cancel() } catch (e: Exception) { }
                main.removeCallbacks(watchdog)
                afterLaunch = null; pendingLaunch = null; waitingUnlock = false
                followUp = false; rounds = 0; retries = 0
                main.postDelayed({ if (!isFinishing && !listening && !busy) listen() }, if (was) 300L else 0L)
            }
            btn("닫기") { finish() }
        }
        val cb: () -> Unit = {
            endBarge()
            val li = afterLaunch
            if (li != null && !isFinishing) {
                // 대답을 다 말한 뒤에 다른 앱(음악, 길 안내, 전화 등)을 연다
                afterLaunch = null
                afterClose = false
                go(li)
            } else if (afterClose && !isFinishing) {
                afterClose = false
                finish()
            } else if (!isFinishing && pendingLaunch != null) {
                // 열 앱이 잠금 해제를 기다리는 중이면 그대로 둔다
            } else if (!isFinishing && !visible) finish()
            else if (!isFinishing && !listening && !busy) {
                // 말이 끝나면 바로 이어서 듣는다 (버튼을 누르지 않고 계속 대화)
                rounds++
                if (rounds > 15) state.text = "더 필요하면 버튼을 누르고 말해 주세요"
                else {
                    followUp = true; silent = 0
                    main.postDelayed({ if (visible && !isFinishing && !listening && !busy && !Speaker.busy() && System.currentTimeMillis() >= WakeService.quietUntil) listen() }, 350)
                }
            }
        }
        myDone = cb
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        visible = true
        top = this
        WakeService.yieldMic()
        try { (getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager).cancel(WakeService.HIT_NID) } catch (e: Exception) { }
        WakeService.sync(this)
        touch()
        if (pendingLaunch != null && !Speaker.busy()) {
            if (!locked()) launchNow() else pendingLaunch?.let { go(it) }
        }
    }

    override fun onStop() {
        visible = false
        if (top === this) top = null
        main.removeCallbacks(idleClose)
        if (pendingLaunch != null) main.postDelayed(idleClose, 45000)   // 잠금을 안 풀고 화면을 끄면 45초 뒤에 스스로 닫는다
        main.removeCallbacks(watchdog)
        val was = listening
        listening = false
        barge = false
        if (was) try { sr?.cancel() } catch (e: Exception) { }
        if (busy) cancelReq()         // 화면을 떠났으면 생각 중이던 대답은 버린다 (나중에 서비스 대화에 끼어들지 않게)
        if (!busy && !Speaker.busy() && !isFinishing && !isChangingConfigurations && !waitingUnlock && pendingLaunch == null) finish()
        super.onStop()
    }

    /** 아무 일도 없이 45초가 지나면 화면을 닫아 배터리를 아낀다. */
    private val idleClose = object : Runnable {
        override fun run() {
            if (isFinishing) return
            if (listening || busy || Speaker.busy()) main.postDelayed(this, 15000) else finish()
        }
    }

    private fun touch() {
        main.removeCallbacks(idleClose)
        main.postDelayed(idleClose, 45000)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        cancelReq()
        val say = i?.getStringExtra("say")
        if (!say.isNullOrBlank()) {
            main.removeCallbacks(watchdog)
            val was = listening
            listening = false
            if (was) try { sr?.cancel() } catch (e: Exception) { }
            // 부르기 서비스가 넘겨준 '말한 뒤 열 화면' (잠금 화면에서 부른 길 안내·전화 등). 잠금을 풀면 바로 열린다.
            @Suppress("DEPRECATION")
            afterLaunch = try { i.getParcelableExtra<Intent>("open") } catch (e: Exception) { null }
            afterClose = false
            pendingLaunch = null
            state.text = "읽어 드릴게요"
            heard.text = ""
            answer.text = say
            touch()
            barge = false
            Speaker.say(say, this, myDone)
            bargeLater(say)
        } else {
            followUp = false
            rounds = 0
            afterLaunch = null
            pendingLaunch = null
            endBarge()
            Speaker.stop()
            Extras.interrupted()
            if (!listening) listen()
        }
    }

    private fun listen() {
        if (busy) return
        endBarge()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            if (locked()) state.text = "잠금을 풀고 마이크 권한을 허용해 주세요"
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            state.text = "이 휴대폰에서 음성 인식을 쓸 수 없어요"
            return
        }
        // 인식기는 하나를 계속 쓴다. 매번 없애고 새로 만들면 연결이 끊겨 오류 11이 난다.
        var r0 = sr
        if (r0 == null) {
            r0 = try { SpeechRecognizer.createSpeechRecognizer(this) } catch (e: Exception) { null }
            if (r0 == null) { state.text = "음성 인식을 시작하지 못했어요"; return }
            sr = r0
            r0.setRecognitionListener(listener)
        }
        val r: SpeechRecognizer = r0
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        heard.text = ""
        state.text = "준비 중이에요"
        touch()
        listening = true
        main.removeCallbacks(watchdog)
        try {
            r.startListening(i)
            main.postDelayed(watchdog, 8000)       // 인식기가 아무 대답이 없으면 다시 연결한다
        } catch (e: Exception) { listening = false; dropRecognizer(); state.text = "음성 인식을 시작하지 못했어요" }
    }

    /** 인식기가 멈춰 버렸을 때(대답 없음) 새로 연결한다. */
    private val watchdog = Runnable { if (listening && !isFinishing) { listening = false; recover() } }

    /** 인식기를 새로 만들어 조용히 다시 듣는다. 세 번 해도 안 되면 버튼을 안내한다. */
    private fun recover() {
        main.removeCallbacks(watchdog)
        dropRecognizer()
        if (retries < 3 && visible && !isFinishing) {
            retries++
            state.text = "준비 중이에요"
            main.postDelayed({ if (visible && !isFinishing && !listening && !busy && !Speaker.busy() && System.currentTimeMillis() >= WakeService.quietUntil) listen() }, 400L * retries)
            return
        }
        retries = 0
        state.text = "음성 인식이 잠깐 끊겼어요. 버튼을 누르고 다시 말해 주세요"
    }

    private fun dropRecognizer() {
        try { sr?.destroy() } catch (e: Exception) { }
        sr = null
    }

    private val listener = object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { if (barge) return; main.removeCallbacks(watchdog); main.postDelayed(watchdog, 30_000); retries = 0; state.text = "듣고 있어요…" }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { if (barge) return; state.text = "생각하고 있어요…"; main.removeCallbacks(watchdog); main.postDelayed(watchdog, 10000) }
            override fun onError(error: Int) {
                if (!listening) return            // 우리가 스스로 멈춘 뒤에 늦게 오는 오류는 무시한다
                if (barge) {
                    // 말하는 동안의 "그만" 듣기: 조용히 다시 듣는다
                    barge = false; listening = false
                    if (error == 11 || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) dropRecognizer()
                    main.postDelayed({ bargeListen() }, 600)
                    return
                }
                listening = false
                main.removeCallbacks(watchdog)
                touch()
                // 연결 끊김(11) · 인식기 바쁨(8) · 내부 오류(5): 인식기를 새로 만들어 조용히 다시 듣는다
                if (error == 11 || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) { recover(); return }
                if (followUp && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                    // 대답이 없으면 한 번 더 기다려 보고, 그래도 없으면 멈춘다
                    if (silent < 1 && visible && !isFinishing) { silent++; main.postDelayed({ if (visible && !isFinishing && !listening && !busy && !Speaker.busy() && System.currentTimeMillis() >= WakeService.quietUntil) listen() }, 600); return }
                    state.text = "더 필요하면 버튼을 누르고 말해 주세요"
                    return
                }
                state.text = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "잘 못 들었어요. 버튼을 누르고 다시 말해 주세요"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "인터넷 연결을 확인해 주세요"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "마이크 권한이 필요해요"
                    else -> "다시 시도해 주세요 (오류 $error)"
                }
            }
            override fun onResults(results: Bundle?) {
                if (!listening) return
                if (barge) {
                    barge = false; listening = false
                    val bt = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                    if (hitStop(bt)) stopSpeaking() else main.postDelayed({ bargeListen() }, 300)
                    return
                }
                listening = false
                main.removeCallbacks(watchdog)
                val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                if (t.isBlank()) { state.text = "잘 못 들었어요"; return }
                heard.text = "“$t”"
                silent = 0
                if (bye.matches(t.trim())) { finish(); return }
                think(t)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                if (barge) { if (listening && hitStop(t)) stopSpeaking(); return }
                if (t.isNotBlank()) heard.text = t
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun think(q: String) {
        if (busy) return
        afterLaunch = null
        afterClose = false
        busy = true
        val g = ++req
        val myGate = Actions.SaveGate()
        gate = myGate
        state.text = "생각하고 있어요…"
        Thread {
            Actions.launch = null; Actions.closeAfter = false; Actions.noClock = false
            Actions.gate = myGate
            val a = try { Brain.reply(applicationContext, q) } catch (e: Exception) { "문제가 생겼어요. 다시 말해 주세요." }
            val li0 = Actions.launch
            val close0 = Actions.closeAfter
            Actions.launch = null; Actions.closeAfter = false; Actions.gate = null
            main.post {
                // 그사이 다른 요청이 시작됐으면 이 대답은 버린다. 새 요청의 상태(busy)는 건드리지 않는다.
                if (g != req) return@post
                busy = false
                if (isFinishing || isDestroyed) return@post
                afterLaunch = li0
                afterClose = close0
                // 다른 앱을 열어야 하는데 잠겨 있으면, 잠금을 풀어 달라고 말로도 알려 준다
                val out = if (li0 != null && !quietIntent(li0) && locked()) "$a 잠금을 풀어 주세요." else a
                answer.text = out
                state.text = "말하고 있어요"
                touch()
                Speaker.say(out, this, myDone)
                bargeLater(out)
            }
        }.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) listen()
        else state.text = "마이크 권한을 허용해 주세요"
    }

    override fun onDestroy() {
        main.removeCallbacks(idleClose)
        main.removeCallbacks(watchdog)
        if (top === this) top = null
        try { unregisterReceiver(unlockRx) } catch (e: Exception) { }
        cancelReq()
        // 이 화면이 하던 말만 멈춘다 (새로 열린 화면이나 서비스가 하는 말은 건드리지 않는다)
        Speaker.stopIf(this)
        try { sr?.destroy() } catch (e: Exception) { }
        super.onDestroy()
    }
}
