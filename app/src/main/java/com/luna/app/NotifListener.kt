package com.luna.app

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class NotifListener : NotificationListenerService() {
    /** 답장을 보낼 수 있는 대화 하나 */
    /** cid: 그 대화를 가리키는 표시(대화 바로가기 ID, 없으면 알림의 tag·id). 이름이 같은 다른 대화를 구분하는 데 쓴다. */
    class Target(val name: String, val app: String, val action: Notification.Action, val time: Long, val group: Boolean = false, val cid: String = "")

    private class Parsed(val app: String, val room: String, val sender: String, val body: String, val isKakao: Boolean, val isGroup: Boolean, val key: String)

    companion object {
        private const val KAKAO = "com.kakao.talk"
        private val SMS = setOf("com.samsung.android.messaging", "com.google.android.apps.messaging")
        private val MAIL = setOf("com.google.android.gm", "com.nhn.android.mail", "com.samsung.android.email.provider", "com.microsoft.office.outlook", "net.daum.android.mail")
        private val DIALER = setOf("com.samsung.android.dialer", "com.samsung.android.incallui", "com.google.android.dialer")

        @Volatile var instance: NotifListener? = null
        private val targets = LinkedHashMap<String, Target>()
        private val sent = HashMap<String, Long>()

        /** 방금 내가 루나로 보낸 글이 알림에 다시 나타난 것인지 */
        private fun isMine(room: String, body: String): Boolean {
            synchronized(sent) {
                val t = sent[room + "\n" + body.trim()] ?: return false
                return System.currentTimeMillis() - t < 120_000L
            }
        }

        /** 검사용: 실제 전송 대신 불린다 (앱에서는 항상 null) */
        @Volatile var sendHook: ((Target, String) -> Boolean)? = null

        /** 이름마다, 최근 하루 동안 그 이름으로 온 대화들(앱·단톡 여부·대화 표시)과 마지막으로 본 시각 */
        private val kinds = HashMap<String, HashMap<String, Long>>()
        private fun sig(t: Target) = t.app + "|" + t.group + "|" + t.cid
        private fun live(name: String): List<String> {
            val now = System.currentTimeMillis()
            return kinds[name]?.filter { now - it.value < 86_400_000L }?.keys?.toList() ?: emptyList()
        }
        /** 같은 이름으로 서로 다른 대화(다른 앱, 다른 방, 다른 사람)가 섞여 온 적이 있는지 */
        fun mixed(name: String): Boolean = synchronized(targets) { live(name).size > 1 }
        /** 같은 이름이면서 앱도 같은 대화가 둘 이상인지 (동명이인의 개인톡 등). 이때는 루나가 고를 수 없다. */
        fun sameAppTwins(name: String, app: String): Boolean = synchronized(targets) { live(name).count { it.startsWith("$app|") } > 1 }

        fun cidOf(sbn: StatusBarNotification): String =
            try { sbn.notification.shortcutId } catch (e: Throwable) { null } ?: ((sbn.tag ?: "") + "#" + sbn.id)

        fun remember(t: Target) {
            synchronized(targets) {
                kinds.getOrPut(t.name) { HashMap() }[sig(t)] = System.currentTimeMillis()
                if (kinds.size > 200) kinds.clear()
                targets.remove(t.name)
                targets[t.name] = t
                while (targets.size > 40) targets.remove(targets.keys.first())
            }
        }

        /** 답장할 수 있는 대화들. 최근 것이 앞에 온다. */
        fun replyTargets(): List<Target> {
            try { instance?.rescan() } catch (e: Exception) { }
            synchronized(targets) { return targets.values.sortedByDescending { it.time } }
        }

        /** name 대화에 text를 보낸다. 성공하면 true. */
        /**
         * name 대화에 text를 보낸다. 성공하면 true.
         * expect가 있으면, 지금 그 이름에 걸린 대화가 처음 고른 것과 같은 대화(앱·단톡 여부·대화 표시)일 때만 보낸다.
         * 같은 대화에서 새 메시지가 와서 알림이 갱신된 것은 괜찮다.
         */
        fun send(ctx: Context, name: String, text: String, expect: Target? = null): Boolean {
            val t = synchronized(targets) { targets[name] } ?: return false
            if (expect != null && (t.app != expect.app || t.group != expect.group || t.cid != expect.cid)) {
                Store.log(ctx, "❌ 보내지 않음 · ${t.name} 이름의 알림이 다른 대화의 것으로 바뀜")
                return false
            }
            sendHook?.let { return it(t, text) }
            val ris = t.action.remoteInputs ?: return false
            return try {
                val i = Intent()
                val b = Bundle()
                for (r in ris) b.putCharSequence(r.resultKey, text)
                RemoteInput.addResultsToIntent(ris, i, b)
                synchronized(sent) { sent[t.name + "\n" + text.trim()] = System.currentTimeMillis() }
                t.action.actionIntent.send(ctx, 0, i)
                Store.addMsg(ctx, Store.Msg(System.currentTimeMillis(), t.app, t.name, "나", text))
                Store.log(ctx, "↗️ 보냄 · ${t.name}: " + text.take(40))
                true
            } catch (e: Exception) {
                synchronized(targets) { targets.remove(name) }
                Store.log(ctx, "❌ 보내기 실패 · ${t.name}")
                false
            }
        }

        private fun replyAction(n: Notification): Notification.Action? {
            val list = ArrayList<Notification.Action>()
            n.actions?.let { list.addAll(it) }
            try { list.addAll(Notification.WearableExtender(n).actions) } catch (e: Exception) { }
            return list.firstOrNull { a ->
                val ris = a.remoteInputs
                a.actionIntent != null && ris != null && ris.any { it.allowFreeFormInput }
            }
        }
    }

    private val urgentWords = Regex("급해|급한 ?일|응급|사고 ?났|빨리 ?(연락|전화)|전화 ?좀 ?받|큰일")
    private val smishWords = Regex("택배|배송|주소|결제|승인|환급|과태료|범칙금|부고|청첩|검찰|경찰|계정|차단|본인 ?확인|국민 ?건강|건강 ?검진")
    private val linkRe = Regex("https?://|bit\\.ly|me2\\.|han\\.gl|url\\.kr|\\w+\\.(xyz|top|shop|club|site|online)(/|\\b)")
    private val missed = HashMap<String, Long>()

    override fun onListenerConnected() {
        instance = this
        try { rescan() } catch (e: Exception) { }
    }

    override fun onListenerDisconnected() {
        instance = null
        // 휴대폰이 연결을 끊어도 다시 붙도록 요청한다
        try { requestRebind(android.content.ComponentName(this, NotifListener::class.java)) } catch (e: Exception) { }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try { handle(sbn) } catch (e: Exception) { }
    }

    /** 지금 떠 있는 알림에서 답장 버튼을 다시 모은다. */
    fun rescan() {
        val list = try { activeNotifications } catch (e: Exception) { null } ?: return
        for (sbn in list) {
            try {
                val p = parse(sbn) ?: continue
                val a = replyAction(sbn.notification) ?: continue
                remember(Target(p.room, p.app, a, sbn.postTime, p.isGroup, cidOf(sbn)))
            } catch (e: Exception) { }
        }
    }

    @Suppress("DEPRECATION")
    private fun parse(sbn: StatusBarNotification): Parsed? {
        val pkg = sbn.packageName
        val isKakao = pkg == KAKAO
        if (!isKakao && pkg !in SMS) return null
        val n = sbn.notification ?: return null
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
        val ex = n.extras ?: return null
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        var sender = title
        var body = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        var key = ""
        val msgs = ex.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (msgs != null && msgs.isNotEmpty()) {
            val last = msgs[msgs.size - 1] as? Bundle
            if (last != null) {
                // 알림창에서 내가 직접 답장하면 내 글이 맨 끝에 붙어 다시 온다 (보낸 사람 정보가 없다). 받은 메시지로 치지 않는다.
                if (msgs.size > 1 && last.getCharSequence("sender") == null && !last.containsKey("sender_person")) return null
                last.getCharSequence("text")?.toString()?.let { if (it.isNotBlank()) body = it }
                last.getCharSequence("sender")?.toString()?.let { if (it.isNotBlank()) sender = it }
                val mt = last.getLong("time", 0L)
                if (mt > 0L) key = mt.toString()
            }
        }
        val conv = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        val sub = ex.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val room = when {
            !conv.isNullOrBlank() -> conv
            !sub.isNullOrBlank() -> sub
            else -> title
        }
        if (body.isBlank() || room.isBlank()) return null
        return Parsed(if (isKakao) "카카오톡" else "문자", room, sender, body, isKakao, room != sender, key)
    }

    private fun handle(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        if (pkg == packageName) return
        val pr = Prefs(this)

        if (pr.adCleanOn && !sbn.isOngoing) {
            val ex0 = sbn.notification?.extras
            val all = (ex0?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "") + " " + (ex0?.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: "") +
                " " + (ex0?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: "")
            if (all.contains("(광고)") || all.contains("[광고]")) {
                try { cancelNotification(sbn.key) } catch (e: Exception) { }
                Store.log(this, "🧹 광고 알림 정리: " + all.trim().take(30))
                return
            }
        }

        if (pkg in DIALER) {
            val ex = sbn.notification?.extras ?: return
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
            if (title.contains("부재중") || text.contains("부재중")) {
                val who = (if (title.contains("부재중")) text else title).trim()
                if (who.isBlank()) return
                val now = System.currentTimeMillis()
                if (Store.addMsg(this, Store.Msg(now, "전화", who, who, "부재중 전화 " + Fmt.clock(now)))) {
                    Store.log(this, "📞 부재중 전화 · $who")
                }
                val last = missed[who]
                missed[who] = now
                if (pr.urgentOn && last != null && now - last in 20_000L..10 * 60_000L) {
                    Notifier.post(this, Notifier.CH_URGENT, "urgent-call-$who", "🚨 연속 부재중 전화", "$who 님이 10분 안에 두 번 이상 전화했어요.")
                }
            }
            return
        }

        if (pkg in MAIL) {
            // 메일은 알림에 보이는 만큼만(보낸 사람, 제목, 앞부분) 기억해 둔다. "메일 읽어 줘"에 쓴다.
            val n = sbn.notification ?: return
            if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0 || sbn.isOngoing) return
            val ex = n.extras ?: return
            val from = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
            val subj = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim() ?: ""
            if (from.isBlank() || subj.isBlank()) return
            if (Store.addMsg(this, Store.Msg(System.currentTimeMillis(), "메일", from, from, subj.take(300), "mail" + sbn.key)))
                Store.log(this, "✉️ 메일 · $from: " + subj.take(24))
            return
        }

        val p = parse(sbn) ?: return
        if (isMine(p.room, p.body)) return
        val a = replyAction(sbn.notification)
        if (a != null) remember(Target(p.room, p.app, a, System.currentTimeMillis(), p.isGroup, cidOf(sbn)))

        val m = Store.Msg(System.currentTimeMillis(), p.app, p.room, p.sender, p.body, p.key)
        if (!Store.addMsg(this, m)) return

        val room = p.room
        val sender = p.sender
        val body = p.body
        val head = if (p.isGroup) "$room · $sender" else sender
        Store.log(this, "💬 ${p.app} · $head: " + body.take(24))
        try { Extras.onMessage(this, head, body, p.isGroup, room) } catch (e: Exception) { }   // 운전 모드면 소리 내어 읽는다

        if (pr.urgentOn && urgentWords.containsMatchIn(body)) {
            Notifier.post(this, Notifier.CH_URGENT, "urgent-$room", "🚨 급한 연락: $head", body, "$sender 님의 급한 연락이에요. $body")
        } else if (p.isKakao && pr.roomList().any { room.contains(it) || sender.contains(it) }) {
            Notifier.post(this, Notifier.CH_POPUP, "room-$room", "💬 $head", body, "$head. $body")
        } else if (p.isKakao && p.isGroup && pr.nameList().any { body.contains(it) }) {
            Notifier.post(this, Notifier.CH_POPUP, "name-$room", "🙋 $room 에서 나를 불렀어요", "$sender: $body", "$room 에서 $sender 님이 불렀어요. $body")
        } else if (p.isKakao && p.isGroup && Regex("공지|투표|필독").containsMatchIn(body)) {
            Notifier.post(this, Notifier.CH_INFO, "notice-$room", "📢 $room 공지", "$sender: $body")
        }

        if (!p.isKakao && pr.smishOn && linkRe.containsMatchIn(body) && smishWords.containsMatchIn(body)) {
            Notifier.post(this, Notifier.CH_POPUP, "smish-" + body.hashCode(), "⚠️ 사기 문자일 수 있어요", "링크를 누르지 마세요. 보낸 곳: $sender\n$body")
            Store.log(this, "⚠️ 사기 의심 문자 · $sender")
        }

        if (pr.detectOn && pr.apiKey.isNotBlank() && Detector.maybe(body)) {
            Thread { try { Detector.analyze(this, m) } catch (e: Exception) { } }.start()
        }
    }
}
