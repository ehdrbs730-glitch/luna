package com.luna.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * "헤이 루나" 라고 부르면 듣기 화면을 여는 서비스 (시험 기능, 기본은 꺼짐).
 * 휴대폰의 음성 인식을 계속 돌리면서 부르는 말이 들리는지만 본다. 들은 내용은 저장하지 않는다.
 */
class WakeService : Service() {
    companion object {
        /** 이 기능을 뺀 판을 만들 때는 false로 바꾼다 (매니페스트의 서비스와 권한도 함께 뺀다). */
        const val ENABLED = true
        @Volatile var running = false
        @Volatile private var self: WakeService? = null
        /** 알람이 울리는 동안에는 마이크를 쓰지 않는다 (알람 소리가 묻히지 않게). */
        @Volatile var quietUntil = 0L
        private const val NID = 7701
        const val HIT_NID = 7702
        private const val CH_BG = "wake_bg"
        private const val CH_HIT = "wake_hit"
        private const val OFF = "com.luna.app.WAKE_OFF"
        private const val STOP_TALK = "com.luna.app.STOP_TALK"

        fun micOk(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        /** 설정에 맞게 켜거나 끈다. 화면이 보이는 동안에만 불러야 한다 (백그라운드에서는 마이크 서비스를 시작할 수 없다). */
        fun sync(ctx: Context) {
            if (!ENABLED) return
            val want = Prefs(ctx).wakeOn && micOk(ctx)
            try {
                if (want && !running) ctx.startForegroundService(Intent(ctx, WakeService::class.java))
                else if (!want && running) ctx.stopService(Intent(ctx, WakeService::class.java))
            } catch (e: Exception) { Store.log(ctx, "⚠️ 헤이 루나 시작 실패 · " + (e.message ?: "").take(80)) }
        }

        /** 듣기 화면이 마이크를 써야 할 때 바로 비켜 준다. */
        fun yieldMic() {
            val s = self ?: return
            val r = Runnable { s.endTalk(false); s.halt(); s.nextAt = System.currentTimeMillis() + 1500 }
            if (Looper.myLooper() == Looper.getMainLooper()) r.run() else s.main.post(r)
        }

        private val stopRe = Regex("그만|고만|구만|멈춰|멈처|스톱|스탑|조용|시끄러|됐어|닥쳐|잠깐만")

        /** 루나가 말하는 동안 들린 말에 "그만"이 있는지. 루나가 지금 하는 말에 같은 낱말이 있으면 자기 목소리일 수 있어서 넘어간다. */
        fun saidStop(heard: String, speaking: String): Boolean {
            val h = heard.replace(" ", "")
            // 인식기는 루나 목소리도 함께 받아 적어서 "그만"이 글 한가운데에 들어갈 수 있다. 그래서 전체에서 찾는다.
            // 루나가 지금 하는 말에 들어 있는 낱말만 빼고 본다 (예: "잠깐만 기다려 주세요"를 말하는 중에도 "그만"은 듣는다)
            val sp = speaking.replace(" ", "")
            return stopRe.findAll(h).any { !sp.contains(it.value) }
        }

        fun overlayOk(ctx: Context) = try { android.provider.Settings.canDrawOverlays(ctx) } catch (e: Exception) { false }
        /** 이 판에 '다른 앱 위에 표시' 권한이 들어 있는지 (뺀 판에서는 설정 버튼을 숨긴다) */
        fun overlayDeclared(ctx: Context) = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.contains("android.permission.SYSTEM_ALERT_WINDOW") == true
        } catch (e: Exception) { false }

        /** 부르는 말인지 판단한다. 음성 인식이 자주 틀리게 받아 적는 꼴도 함께 받는다. */
        fun matches(text: String, lunaName: String): Boolean {
            val full = text.lowercase().replace(Regex("[\\s,.!?~]"), "")
            if (full.isEmpty()) return false
            val t = full.takeLast(16)       // 앞에 다른 말(TV 소리, 대화)이 길게 붙어 있어도 끝부분만 본다
            val name = lunaName.lowercase().replace(" ", "")
            val names = ArrayList<String>()
            names.add(Regex.escape(name))
            if (name == "루나") names.addAll(listOf("누나", "로나", "루낭", "룬아", "유나", "루라", "luna", "runa", "lunar"))
            val hey = "(헤이|해이|혜이|헤이야|hey|헤)"
            if (Regex(hey + "(" + names.joinToString("|") + ")").containsMatchIn(t)) return true
            // 소리가 거의 같은 것도 받는다 (에이 루나, 헤이 로나, 해이 루다 …). 끝부분 몇 글자가 "헤이+이름"과 자모 두 개 이내로 다르면 부른 것으로 본다.
            val want = "헤이$name"
            if (name.length >= 2) for (len in intArrayOf(want.length, want.length - 1, want.length + 1)) {
                if (len < 3 || t.length < len) continue
                val w = t.takeLast(len)
                if (w.contains(name.take(1)) || w.contains(name.takeLast(1)) || w.startsWith("헤") || w.startsWith("해") || w.startsWith("에") || w.startsWith("애")) {
                    if (Actions.jamoDistance(w, want) <= 2) return true
                }
            }
            return full == name + "야" || full == name + "아" || full == name + name
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var sr: SpeechRecognizer? = null
    private var listening = false
    private var startedAt = 0L
    @Volatile private var nextAt = 0L
    private var onDevice = true
    private var fails = 0
    private var lastHit = 0L
    private var wl: PowerManager.WakeLock? = null
    private var loggedMode = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH_BG, "헤이 루나 듣는 중", NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel(CH_HIT, "헤이 루나 불렀을 때", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) })
        val off = PendingIntent.getService(this, 1, Intent(this, WakeService::class.java).setAction(OFF), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CH_BG)
            .setSmallIcon(R.drawable.ic_moon_mono)
            .setContentTitle("“헤이 " + Prefs(this).lunaName + "” 듣는 중")
            .setContentText("부르면 바로 대답해요. 배터리를 평소보다 더 써요.")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "끄기", off).build())
            .build()
        try {
            startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            // 백그라운드에서 다시 살아난 경우에는 마이크를 쓸 수 없다. 앱을 한 번 열면 다시 켜진다.
            Store.log(this, "⚠️ 헤이 루나를 켜지 못했어요. 루나 앱을 한 번 열어 주세요 · " + (e.javaClass.simpleName))
            try { Notifier.post(this, Notifier.CH_INFO, "wakeoff", "헤이 루나가 꺼졌어요", "눌러 주면 다시 켜져요.", "네, 다시 듣고 있을게요.") } catch (x: Exception) { }
            stopSelf()
            return
        }
        self = this
        running = true
        try {
            wl = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "luna:wake")
            wl?.setReferenceCounted(false)
            wl?.acquire()
        } catch (e: Exception) { }
        Store.log(this, "👂 헤이 루나 듣기 시작")
        main.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP_TALK) {
            // 알림의 '말 멈춤' 버튼
            if (talk != 0) { Speaker.stop(); endTalk(true) }
            return START_STICKY
        }
        if (intent?.action == OFF) {
            Prefs(this).wakeOn = false
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (self === this) { running = false; self = null }
        main.removeCallbacksAndMessages(null)
        endTalk(true)
        drop()
        try { wl?.release() } catch (e: Exception) { }
        super.onDestroy()
    }

    /** 0.7초마다 상태를 보고, 쉬고 있으면 다시 듣기 시작한다. */
    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val now = System.currentTimeMillis()
            try {
                if (!Prefs(this@WakeService).wakeOn || !micOk(this@WakeService)) { stopSelf(); return }
                if (talk != 0) {
                    // 화면 없이 대화하는 중: 너무 오래 멈춰 있으면 끝낸다
                    if (talk == 1 && now - talkAt > 15_000L) endTalk(true)
                    else if (talk == 2 && now - talkAt > 40_000L && !Speaker.busy()) endTalk(true)
                } else if (listening) {
                    // 인식기가 아무 대답 없이 멈춰 있으면 새로 만든다
                    if (now - startedAt > 25_000L) { halt(); drop(); nextAt = now + 500 }
                    else if (blocked()) halt()
                } else if (now >= nextAt && !blocked()) listen()
            } catch (e: Exception) { }
            main.postDelayed(this, 700)
        }
    }

    /** 루나가 말하는 중이거나, 듣기 화면이 떠 있거나, 통화 중이면 듣지 않는다. */
    private fun blocked(): Boolean {
        if (talk != 0) return true
        if (ListenActivity.alive || Speaker.busy()) return true
        if (System.currentTimeMillis() < quietUntil) return true
        return try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            // 음악이나 영상이 나오는 동안에는 듣지 않는다 (인식기가 소리를 끊거나 줄이는 것을 막는다)
            // 설정에서 '노래가 나올 때도 듣기'를 켜 두면 계속 듣는다
            if (am.isMusicActive && !Prefs(this).wakeOnMusic) return true
            val m = am.mode
            m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION || m == AudioManager.MODE_RINGTONE
        } catch (e: Exception) { false }
    }

    private fun halt() {
        val was = listening
        listening = false
        if (was) try { sr?.cancel() } catch (e: Exception) { }
    }

    private fun drop() {
        listening = false
        try { sr?.destroy() } catch (e: Exception) { }
        sr = null
    }

    private fun listen() {
        var r = sr
        if (r == null) {
            val dev = onDevice && try { SpeechRecognizer.isOnDeviceRecognitionAvailable(this) } catch (e: Exception) { false }
            r = try {
                if (dev) SpeechRecognizer.createOnDeviceSpeechRecognizer(this) else SpeechRecognizer.createSpeechRecognizer(this)
            } catch (e: Exception) { null }
            if (r == null) { nextAt = System.currentTimeMillis() + 10_000L; return }
            onDevice = dev
            val mode = if (dev) "휴대폰 안에서 인식" else "기본 인식"
            if (mode != loggedMode) { loggedMode = mode; Store.log(this, "👂 헤이 루나 · $mode") }
            r.setRecognitionListener(listener)
            sr = r
        }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        if (!onDevice) i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        // 부르는 말을 더 잘 알아듣게 힌트를 준다 (지원하는 인식기에서만 쓰인다)
        if (android.os.Build.VERSION.SDK_INT >= 33) try {
            val nm = Prefs(this).lunaName
            i.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, arrayListOf("헤이 $nm", "$nm", "${nm}야"))
        } catch (e: Exception) { }
        listening = true
        startedAt = System.currentTimeMillis()
        try { r.startListening(i) } catch (e: Exception) { drop(); nextAt = System.currentTimeMillis() + 3000 }
    }

    private fun heard(b: Bundle?) {
        val list = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
        val name = Prefs(this).lunaName
        if (list.any { matches(it, name) }) hit()
    }

    private fun hit() {
        val now = System.currentTimeMillis()
        if (now - lastHit < 4000L) return
        lastHit = now
        halt()
        nextAt = now + 3000L
        Store.log(this, "👂 불렀어요")
        // 휴대폰을 쓰는 중에는 다른 앱 위로 화면을 띄울 수 없다. 그래서 화면 없이 바로 듣고 말로 대답한다.
        val inUse = try {
            (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive &&
                !(getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager).isKeyguardLocked
        } catch (e: Exception) { false }
        // 화면이 꺼져 있거나 잠겨 있어도 똑같이 말로 듣고 말로 대답한다 (화면을 볼 필요가 없게)
        if (!ListenActivity.alive) { startTalk(); return }
        if (inUse) Store.log(this, "👂 듣기 화면이 떠 있어서 그 화면으로 받아요")
        val i = Intent(this, ListenActivity::class.java)
        i.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        // 화면이 꺼져 있거나 잠겨 있으면 전체 화면 알림이 듣기 화면을 바로 띄운다.
        // 휴대폰을 쓰는 중이면 위쪽에 알림이 뜨고, 누르면 열린다.
        try {
            val p = PendingIntent.getActivity(this, 3, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(this, CH_HIT)
                .setSmallIcon(R.drawable.ic_moon_mono)
                .setContentTitle("🌙 네, 말씀하세요")
                .setContentText("눌러서 " + Prefs(this).lunaName + "에게 말하기")
                .setCategory(Notification.CATEGORY_CALL)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(p)
                .setFullScreenIntent(p, true)
                .setAutoCancel(true)
                .setTimeoutAfter(8000)
                .build()
            val nmgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nmgr.cancel(HIT_NID)
            nmgr.notify(HIT_NID, n)
        } catch (e: Exception) { }
        try { startActivity(i) } catch (e: Exception) { }
    }

    // ---------- 화면 없이 대화하기 (휴대폰을 쓰는 중에 불렀을 때) ----------

    /** 0: 부르는 말 기다림, 1: 할 말 듣는 중, 2: 생각하거나 말하는 중 */
    private var talk = 0
    private var talkAt = 0L
    private var talkRounds = 0
    /** 요청 번호. 대화가 끝나거나 새 요청이 시작되면 바뀌고, 번호가 다른 예전 대답·완료 신호는 버린다. */
    private var talkGen = 0
    private var gate: Actions.SaveGate? = null
    private var cmdSr: SpeechRecognizer? = null
    private val byeRe = Regex("^(그만|그만해|됐어|닫아|끝|종료|고마워|고마워요|조용|조용히 ?해|나가|아니야|아니)[.! ]*$")

    private fun talkNote(title: String, text: String, open: Intent?, stoppable: Boolean = false) {
        try {
            val i = open ?: Intent(this, ListenActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val p = PendingIntent.getActivity(this, if (open != null) 5 else 4, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(this, CH_HIT)
                .setSmallIcon(R.drawable.ic_moon_mono)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(p)
                .setAutoCancel(true)
                .setTimeoutAfter(if (open != null) 30_000L else 12_000L)
                .apply {
                    if (stoppable) addAction(Notification.Action.Builder(null, "말 멈춤",
                        PendingIntent.getService(this@WakeService, 6, Intent(this@WakeService, WakeService::class.java).setAction(STOP_TALK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
                }
                .build()
            val nmgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nmgr.cancel(HIT_NID)
            nmgr.notify(HIT_NID, n)
        } catch (e: Exception) { }
    }

    private fun startTalk() {
        talkGen++
        Actions.dropDelete()          // 새 대화: 지난 대화에서 물어 둔 삭제는 버린다
        Brain.dropPending()           // 물어 둔 "뭐라고 보낼까요?"와 초안도 버린다
        halt()
        talkRounds = 0
        Speaker.init(this)
        talkNote("🌙 네, 말씀하세요", "듣고 있어요. 그냥 말하면 돼요.", null)
        talk = 1
        talkAt = System.currentTimeMillis()
        val g = talkGen
        // 노래나 영상이 나오고 있으면 잠깐 멈추게 한다 (대화가 끝나면 돌려준다)
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val fr = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANT).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .build()
            am.requestAudioFocus(fr)
            focusReq = fr
        } catch (e: Exception) { }
        // 들었다는 것을 소리로 알린다: "네" 하고 말한 뒤에 듣기 시작한다
        Speaker.say("네", this, { if (talk == 1 && g == talkGen) { talkAt = System.currentTimeMillis(); cmdListen() } }, { if (g == talkGen) endTalk(true) })
    }
    private var focusReq: android.media.AudioFocusRequest? = null

    private fun cmdListen() {
        if (talk != 1) return
        var r = cmdSr
        if (r == null) {
            r = try { SpeechRecognizer.createSpeechRecognizer(this) } catch (e: Exception) { null }
            if (r == null) { endTalk(true); return }
            r.setRecognitionListener(cmdListener)
            cmdSr = r
        }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        talkAt = System.currentTimeMillis()
        try { r.startListening(i) } catch (e: Exception) { endTalk(true) }
    }

    /** 대화를 끝내고 다시 부르는 말을 기다린다. */
    private fun endTalk(clearNote: Boolean) {
        if (talk == 0 && cmdSr == null) return
        talkGen++
        Actions.dropDelete()          // 대화가 끝나면 물어 둔 삭제도 버린다
        Brain.dropPending()
        gate?.cancel(); gate = null       // 아직 저장을 시작하지 않은 요청은 저장하지 못하게 막는다
        talk = 0
        try { focusReq?.let { (getSystemService(Context.AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(it) } } catch (e: Exception) { }
        focusReq = null
        stopBarge()
        try { cmdSr?.destroy() } catch (e: Exception) { }
        cmdSr = null
        Speaker.stopIf(this)          // 이 서비스가 하던 말만 멈춘다
        nextAt = System.currentTimeMillis() + 800
        if (clearNote) try { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(HIT_NID) } catch (e: Exception) { }
    }

    private fun locked() = try { (getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager).isKeyguardLocked } catch (e: Exception) { true }

    private fun answer(q: String) {
        talk = 2
        talkAt = System.currentTimeMillis()
        val g = ++talkGen
        val canOpen = overlayOk(this)
        val myGate = Actions.SaveGate()
        gate = myGate
        talkNote("🌙 “$q”", "생각하고 있어요…", null)
        Thread {
            Actions.launch = null; Actions.closeAfter = false
            Actions.gate = myGate
            Actions.noClock = !canOpen      // 화면을 바로 열 수 없으면 알람은 루나가 직접 울린다
            val a = try { Brain.reply(applicationContext, q) } catch (e: Exception) { "문제가 생겼어요. 다시 말해 주세요." }
            val li = Actions.launch
            val close = Actions.closeAfter
            Actions.launch = null; Actions.closeAfter = false; Actions.noClock = false; Actions.gate = null
            main.post {
                // 그사이 대화가 끝났거나 다른 요청이 시작됐으면 이 대답은 버린다 (열 화면도 함께)
                if (talk != 2 || g != talkGen) return@post
                talkAt = System.currentTimeMillis()
                val fb = li?.getStringExtra("luna_fallback")
                li?.removeExtra("luna_fallback")
                val isAlarm = li?.action == android.provider.AlarmClock.ACTION_SET_ALARM
                // 앱 알림 전체뿐 아니라 이 알림 종류(채널)만 꺼 둔 경우도 본다
                val notesOn = try {
                    val nmg = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nmg.areNotificationsEnabled() && nmg.getNotificationChannel(CH_HIT)?.importance != NotificationManager.IMPORTANCE_NONE
                } catch (e: Exception) { true }
                // 열 화면이 있을 때: '다른 앱 위에 표시'가 켜져 있으면 말이 끝난 뒤 바로 열고, 아니면 누르는 알림 하나만 남긴다 (두 번 열리지 않게)
                val direct = li != null && canOpen
                // 잠겨 있을 때: 듣기 화면을 잠금 화면 위에 띄워서 말하고, 잠금을 풀면 바로 열리게 넘긴다
                if (li != null && canOpen && !isAlarm && locked()) {
                    val open = Intent(li)
                    if (fb != null) open.putExtra("luna_fallback", fb)
                    val h = Intent(this, ListenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("say", "$a 잠금을 풀면 바로 열려요.").putExtra("open", open)
                    endTalk(true)
                    try { startActivity(h); Store.log(this, "↗️ 잠금 화면에서 듣기 화면으로 넘김"); return@post } catch (e: Exception) {
                        Store.log(this, "⚠️ 듣기 화면을 열지 못함 · " + e.javaClass.simpleName)
                        if (notesOn) talkNote("🌙 눌러서 열기", a, Intent(li))
                        Speaker.say("$a 잠금을 풀고 알림을 누르면 열려요.", this)
                        return@post
                    }
                }
                var say = a
                if (li != null && !direct) {
                    if (notesOn) { talkNote("🌙 눌러서 열기", a, Intent(li), true); say = "$a 위에 뜬 알림을 누르면 열려요." }
                    else say = "$a 그런데 알림이 꺼져 있어서 제가 열 수 없어요. 루나 앱을 열고 다시 말해 주세요."
                } else talkNote("🌙 “$q”", a, null, true)
                val openNow: () -> Unit = {
                    // 실제로 열기 직전에 다시 확인한다
                    if (li != null && g == talkGen && overlayOk(this) && !locked()) {
                        try {
                            startActivity(Intent(li).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            Store.log(this, "↗️ 앱 열기 요청 (부르기) · " + (li.action ?: "").substringAfterLast('.'))
                        } catch (e: Exception) {
                            Store.log(this, "⚠️ 앱 열기 실패 (부르기) · " + e.javaClass.simpleName)
                            var ok = false
                            if (fb != null) ok = try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(fb)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (x: Exception) { false }
                            if (!ok && !isAlarm && notesOn) talkNote("🌙 눌러서 열기", a, Intent(li))
                        }
                    } else if (li != null && g == talkGen && !isAlarm && notesOn) talkNote("🌙 눌러서 열기", a, Intent(li))
                }
                speakingNow = say
                val done: () -> Unit = {
                    stopBarge()
                    if (talk == 2 && g == talkGen) {
                        if (direct) openNow()
                        talkRounds++
                        if (li != null || close || talkRounds >= 6 || System.currentTimeMillis() < quietUntil) endTalk(false)
                        else { talk = 1; talkAt = System.currentTimeMillis(); main.postDelayed({ if (talk == 1 && g == talkGen) cmdListen() }, 350) }
                    }
                }
                // 다른 곳(설정의 미리 듣기 등)이 말을 가로채면 이 대화는 끝내고, 기다리던 '앱 열기'도 버린다
                Speaker.say(say, this, done, { if (g == talkGen) endTalk(true) })
                main.postDelayed({ if (g == talkGen) bargeListen() }, 300)
            }
        }.start()
    }

    // ----- 말하는 도중에 "그만" 듣기 -----
    private var speakingNow = ""
    private var bargeSr: SpeechRecognizer? = null
    private var bargeOn = false
    private var bargeTries = 0

    private fun stopBarge() {
        bargeOn = false
        bargeTries = 0
        try { bargeSr?.destroy() } catch (e: Exception) { }
        bargeSr = null
    }

    private fun bargeListen() {
        if (talk != 2 || !Speaker.busy() || bargeOn || bargeTries >= 25 || !Prefs(this).bargeIn) return
        var r = bargeSr
        if (r == null) {
            r = try { SpeechRecognizer.createSpeechRecognizer(this) } catch (e: Exception) { null } ?: return
            r.setRecognitionListener(bargeListener)
            bargeSr = r
        }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        bargeTries++
        bargeOn = true
        try { r.startListening(i) } catch (e: Exception) { bargeOn = false }
    }

    private fun bargeHeard(b: Bundle?) {
        val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
        if (talk == 2 && saidStop(t, speakingNow)) {
            Speaker.stop()
            Actions.launch = null
            Store.log(this, "🤫 말하는 중에 멈춤")
            stopBarge()
            endTalk(true)
        }
    }

    private val bargeListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
        override fun onPartialResults(partialResults: Bundle?) { if (bargeOn) bargeHeard(partialResults) }
        override fun onResults(results: Bundle?) {
            if (!bargeOn) return
            bargeOn = false
            bargeHeard(results)
            main.postDelayed({ bargeListen() }, 300)
        }
        override fun onError(error: Int) {
            if (!bargeOn) return
            bargeOn = false
            if (error == 11 || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) { try { bargeSr?.destroy() } catch (e: Exception) { }; bargeSr = null }
            main.postDelayed({ bargeListen() }, 600)
        }
    }

    private val cmdListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { if (talk == 1) talkAt = System.currentTimeMillis() }
        override fun onBeginningOfSpeech() { if (talk == 1) talkAt = System.currentTimeMillis() }
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onResults(results: Bundle?) {
            if (talk != 1) return
            val t = (results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: "").trim()
            if (t.isBlank() || byeRe.matches(t)) { endTalk(true); return }
            answer(t)
        }
        override fun onError(error: Int) {
            if (talk != 1) return
            // 처음 한 번은 인식기 문제일 수 있어서 다시 들어 본다. 말이 없었으면 조용히 끝낸다.
            if (talkRounds == 0 && (error == 11 || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) && System.currentTimeMillis() - lastHit < 6000L) {
                try { cmdSr?.destroy() } catch (e: Exception) { }
                cmdSr = null
                val g = talkGen
                main.postDelayed({ if (talk == 1 && g == talkGen) cmdListen() }, 500)
                return
            }
            // 부르고 나서 아무 말도 못 들었으면 조용히 끝내지 않고 알려 준다
            val first = talkRounds == 0
            endTalk(true)
            if (first && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) Speaker.say("못 들었어요. 다시 불러 주세요.", this@WakeService)
        }
    }

    /** 한 번 듣기가 끝나면 다음 확인 시각(0.7초)을 기다리지 않고 곧바로 다시 듣는다. 듣지 않는 빈틈이 길면 부르는 말을 놓친다. */
    private val kick = Runnable {
        try { if (running && talk == 0 && !listening && System.currentTimeMillis() >= nextAt && !blocked()) listen() } catch (e: Exception) { }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
        override fun onPartialResults(partialResults: Bundle?) { if (listening) heard(partialResults) }
        override fun onResults(results: Bundle?) {
            if (!listening) return
            listening = false
            fails = 0
            nextAt = System.currentTimeMillis() + 150
            heard(results)
            main.postDelayed(kick, 170)
        }
        override fun onError(error: Int) {
            if (!listening) return
            listening = false
            val now = System.currentTimeMillis()
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> { fails = 0; nextAt = now + 150; main.postDelayed(kick, 170) }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { Store.log(this@WakeService, "⚠️ 헤이 루나 · 마이크 권한이 없어요"); stopSelf() }
                else -> {
                    drop()
                    fails++
                    if (fails == 1) Store.log(this@WakeService, "⚠️ 헤이 루나 · 인식 오류 $error")
                    // 휴대폰 안 인식이 이 말을 지원하지 않거나 계속 실패하면 기본 인식으로 바꾼다
                    if (onDevice && (error == 12 || error == 13 || fails >= 4)) { onDevice = false; fails = 0 }
                    nextAt = now + minOf(20_000L, 800L * (fails + 1))
                }
            }
        }
    }
}
