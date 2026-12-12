package com.luna.app

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

object Speaker : TextToSpeech.OnInitListener {
    /** 온라인 목소리 (Azure 공식, 한국어) */
    val AZURE_VOICES = listOf(
        "ko-KR-SunHiNeural" to "선희 (여성 · 밝고 또렷함)",
        "ko-KR-JiMinNeural" to "지민 (여성 · 차분함)",
        "ko-KR-SeoHyeonNeural" to "서현 (여성 · 어린 느낌)",
        "ko-KR-SoonBokNeural" to "순복 (여성 · 푸근함)",
        "ko-KR-YuJinNeural" to "유진 (여성 · 부드러움)",
        "ko-KR-InJoonNeural" to "인준 (남성 · 또렷함)",
        "ko-KR-HyunsuNeural" to "현수 (남성 · 자연스러움)",
        "ko-KR-BongJinNeural" to "봉진 (남성 · 묵직함)",
        "ko-KR-GookMinNeural" to "국민 (남성 · 차분함)"
    )

    private var tts: TextToSpeech? = null
    private var ready = false
    private var engine = "__none__"
    private val queue = ArrayList<String>()
    private var appCtx: Context? = null
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    @Volatile private var gen = 0
    @Volatile private var online = false
    private var retried = false
    // 발화 하나에 딸린 것들. say()를 부른 쪽이 직접 넘긴다. (전역 완료 처리를 두면 설정의 미리 듣기 같은 다른 기능이 대화의 완료 처리를 물려받는다)
    private var doneCb: (() -> Unit)? = null
    private var cancelCb: (() -> Unit)? = null
    /** 지금 말하는 발화의 주인 (화면, 서비스). 주인이 없는 발화(미리 듣기, 운전 낭독)는 null */
    @Volatile var owner: Any? = null
        private set
    private var queuedGen = -1

    /** 발화가 끝났을 때(오류 포함). 번호가 다른 예전 발화의 신호는 버리고, 완료 처리는 한 번만 부른다. */
    private fun finish(g: Int) {
        if (g != gen) return
        val cb = doneCb
        doneCb = null; cancelCb = null; owner = null
        cb?.invoke()
    }
    private fun genOf(id: String?): Int = id?.removePrefix("luna-")?.toIntOrNull() ?: -1
    var onReady: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    fun init(ctx: Context) {
        val pr = Prefs(ctx)
        appCtx = ctx.applicationContext
        if (tts != null && engine == pr.ttsEngine) return
        try { tts?.shutdown() } catch (e: Exception) { }
        ready = false
        engine = pr.ttsEngine
        tts = if (engine.isBlank()) TextToSpeech(appCtx, this) else TextToSpeech(appCtx, this, engine)
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { main.post { finish(genOf(utteranceId)) } }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { main.post { finish(genOf(utteranceId)) } }
        })
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ready = true
            applyVoice()
            val q = ArrayList(queue)
            queue.clear()
            // 준비되기 전에 끊은 말은 하지 않는다
            if (queuedGen == gen) for (s in q) phoneSay(s)
            main.post { onReady?.invoke() }
        } else {
            // 엔진이 안 켜졌으면 다음에 다시 시도할 수 있게 비워 둔다
            queue.clear()
            try { tts?.shutdown() } catch (e: Exception) { }
            tts = null
            engine = "__none__"
            val g0 = gen
            main.post { finish(g0) }
        }
    }

    private fun applyVoice() {
        val c = appCtx ?: return
        val t = tts ?: return
        val pr = Prefs(c)
        t.language = Locale.KOREAN
        if (pr.ttsVoice.isNotBlank()) {
            val v = try { t.voices?.firstOrNull { it.name == pr.ttsVoice } } catch (e: Exception) { null }
            if (v != null) t.voice = v
        }
        t.setSpeechRate(pr.rate)
        t.setPitch(pr.pitch)
    }

    private fun phoneSay(text: String) {
        val c = appCtx
        if (tts == null && c != null) init(c)
        if (!ready) { queue.clear(); queue.add(text); queuedGen = gen; return }
        applyVoice()
        var t = text
        val max = TextToSpeech.getMaxSpeechInputLength() - 10
        if (t.length > max) t = t.take(max)
        val r = try { tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "luna-" + gen) } catch (e: Exception) { TextToSpeech.ERROR }
        if (r != TextToSpeech.SUCCESS) {
            // 엔진이 죽었으면 다시 켜고 한 번 더 말해 본다
            if (c != null && !retried) { retried = true; ready = false; queue.clear(); queue.add(text); queuedGen = gen; reset(c) }
            else { val g0 = gen; main.post { finish(g0) } }
        } else retried = false
    }

    /** 말하기. 온라인 목소리를 골랐으면 그 목소리로, 안 되면 휴대폰 목소리로 대신 말한다. 메인 스레드에서 부른다. */
    fun say(text: String, who: Any? = null, done: (() -> Unit)? = null, cancelled: (() -> Unit)? = null) {
        // 다른 발화가 진행 중이었으면 그 주인에게 끊겼다고 알린다 (기다리던 '앱 열기' 등을 버리게)
        val old = cancelCb
        val g = ++gen
        queue.clear()
        doneCb = done; cancelCb = cancelled; owner = who
        if (old != null) try { old.invoke() } catch (e: Exception) { android.util.Log.w("Luna", "취소 처리 오류 " + e.javaClass.simpleName) }
        // 취소 처리가 그 안에서 다시 say()나 stop()을 불렀으면, 그쪽이 더 새 것이므로 이 발화는 접는다
        if (g != gen) return
        if (text.isBlank()) { main.post { finish(g) }; return }
        online = false
        stopPlayer()
        try { tts?.stop() } catch (e: Exception) { }
        val c = appCtx
        if (c != null) {
            val pr = Prefs(c)
            if (pr.voiceKind == "azure" && pr.azureKey.isNotBlank()) {
                online = true
                val key = pr.azureKey
                val region = pr.azureRegion
                val voice = pr.azureVoice
                val rate = pr.rate
                val pitch = pr.pitch
                Thread {
                    var f: File? = null
                    var err = ""
                    try { f = synth(c, key, region, voice, rate, pitch, text) } catch (e: Exception) { err = e.message ?: "오류" }
                    main.post {
                        if (g != gen) return@post
                        val file = f
                        if (file == null || !play(file, g)) {
                            online = false
                            if (err.isNotBlank()) onError?.invoke(err)
                            phoneSay(text)
                        }
                    }
                }.start()
                return
            }
        }
        phoneSay(text)
    }

    private fun play(file: File, g: Int): Boolean {
        return try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener {
                if (player === it) player = null
                try { it.release() } catch (e: Exception) { }
                if (g == gen) { online = false; finish(g) }
            }
            mp.setOnErrorListener { p, _, _ ->
                if (player === p) player = null
                try { p.release() } catch (e: Exception) { }
                if (g == gen) { online = false; finish(g) }
                true
            }
            mp.prepare()
            player = mp
            mp.start()
            true
        } catch (e: Exception) {
            try { file.delete() } catch (x: Exception) { }
            false
        }
    }

    private fun stopPlayer() {
        val p = player
        player = null
        if (p != null) {
            try { p.stop() } catch (e: Exception) { }
            try { p.release() } catch (e: Exception) { }
        }
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

    private fun pct(v: Float, scale: Float, lim: Int): String {
        val n = ((v - 1f) * scale).toInt().coerceIn(-lim, lim)
        return (if (n >= 0) "+" else "") + n + "%"
    }

    /** Azure 공식 음성 합성. 같은 문장은 저장해 둔 파일을 다시 쓴다. */
    private fun synth(ctx: Context, key: String, region: String, voice: String, rate: Float, pitch: Float, text: String): File {
        val dir = File(ctx.cacheDir, "tts")
        if (!dir.exists()) dir.mkdirs()
        val r = pct(rate, 100f, 50)
        val p = pct(pitch, 50f, 40)
        val md = MessageDigest.getInstance("SHA-1").digest("$voice|$r|$p|$text".toByteArray(Charsets.UTF_8))
        val name = md.joinToString("") { String.format("%02x", it) }
        val out = File(dir, "$name.mp3")
        if (out.exists() && out.length() > 200) return out

        val ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='ko-KR'>" +
            "<voice name='$voice'><prosody rate='$r' pitch='$p'>" + esc(text) + "</prosody></voice></speak>"
        val c = URL("https://$region.tts.speech.microsoft.com/cognitiveservices/v1").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 4000
        c.readTimeout = 10000
        c.doOutput = true
        c.setRequestProperty("Ocp-Apim-Subscription-Key", key)
        c.setRequestProperty("Content-Type", "application/ssml+xml")
        c.setRequestProperty("X-Microsoft-OutputFormat", "audio-24khz-48kbitrate-mono-mp3")
        c.setRequestProperty("User-Agent", "luna")
        c.outputStream.use { it.write(ssml.toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        if (code !in 200..299) {
            throw RuntimeException(when (code) {
                401, 403 -> "온라인 목소리 키나 지역이 맞지 않아요"
                429 -> "온라인 목소리 사용량이 잠깐 찼어요"
                else -> "온라인 목소리 오류 $code"
            })
        }
        val tmp = File(dir, "$name.tmp")
        c.inputStream.use { ins -> tmp.outputStream().use { ins.copyTo(it) } }
        if (tmp.length() < 200) { tmp.delete(); throw RuntimeException("온라인 목소리가 비어 있어요") }
        tmp.renameTo(out)
        try {
            val files = dir.listFiles()
            if (files != null && files.size > 80) files.sortedBy { it.lastModified() }.take(40).forEach { it.delete() }
        } catch (e: Exception) { }
        return out
    }

    /** 그 주인의 발화일 때만 멈춘다 */
    fun stopIf(who: Any) { if (owner === who) stop() }

    fun stop() {
        gen++
        queue.clear()
        doneCb = null; cancelCb = null; owner = null
        online = false
        stopPlayer()
        try { tts?.stop() } catch (e: Exception) { }
    }

    /** 지금 말하는 중인지 */
    fun busy(): Boolean = online || (try { tts?.isSpeaking == true } catch (e: Exception) { false })

    fun isReady() = ready

    fun voices(): List<Voice> = try {
        tts?.voices?.filter { it.locale.language == "ko" }?.sortedBy { it.name } ?: emptyList()
    } catch (e: Exception) { emptyList() }

    fun engines(): List<TextToSpeech.EngineInfo> = try { tts?.engines ?: emptyList() } catch (e: Exception) { emptyList() }

    fun reset(ctx: Context) {
        try { tts?.shutdown() } catch (e: Exception) { }
        tts = null
        engine = "__none__"
        init(ctx)
    }
}
