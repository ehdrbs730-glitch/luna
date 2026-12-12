package com.luna.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings

class MainActivity : Activity() {
    private val perms: Array<String>
        get() {
            val l = arrayListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CALENDAR,
                Manifest.permission.WRITE_CALENDAR, Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.POST_NOTIFICATIONS)
            return l.toTypedArray()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notifier.ensure(this)
        Speaker.init(this)
        Alarms.rescheduleAll(this)
    }

    override fun onResume() {
        super.onResume()
        LunaWidget.refresh(this)
        WakeService.sync(this)
        render()
    }

    private fun permsOk() = perms.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun listenerOk(): Boolean {
        val s = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: ""
        return s.contains(packageName)
    }

    private fun batteryOk(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun open(i: Intent) {
        try { startActivity(i) } catch (e: Exception) { }
    }

    private fun appDetails() = open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

    private fun render() {
        val pr = Prefs(this)
        screen {
            label("🌙 " + pr.lunaName, 34f, C.TEXT, true)
            label("버전 0.8.1 · 말로 부르는 내 비서", 14f, C.DIM)
            btn("🎙️ " + pr.lunaName + " 부르기", true) { startActivity(Intent(this@MainActivity, ListenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            btn("⚙️ 설정 (키 · 목소리 · 알림)") { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }

            card {
                label("이렇게 말해 보세요", 18f, C.GOLD, true)
                label("“오늘 날씨 어때?” · “내일 우산 필요해?”\n“새 메시지 읽어 줘” · “민수한테 10분 늦는다고 해 줘”\n“내일 일정 알려 줘” · “토요일 3시에 치과 예약 넣어 줘”\n“8시로 바꿔서 저장해” · “10분 뒤에 빨래 꺼내라고 알려 줘”\n“아침 7시 알람 맞춰 줘” · “3분 타이머”\n“장 볼 거에 우유 추가해 줘” · “메모해 줘, 주차는 지하 2층”\n“아이유 노래 틀어 줘” · “다음 곡” · “소리 키워 줘”\n“강남역 길 안내해 줘” · “엄마한테 전화해 줘”\n“엄마한테 문자 보내 줘, 지금 출발해” · “카톡 열어 줘”\n“가족방에 오늘 늦는다고 보내 줘”\n“매일 아침 8시에 약 먹으라고 알려 줘” · “평일 7시 알람”\n“운전 모드 켜 줘” · “주차했어, 지하 2층” · “차 어디 있어?”\n“근처 약국 찾아 줘” · “택배 뭐 와?” · “뉴스 알려 줘” · “메일 왔어?”\n“손전등 켜 줘” · “컴퓨터 켜 줘” · “가족방 요약해 줘”\n“그만” 이라고 하면 닫혀요.", 14f, C.DIM)
            }

            card {
                label("준비 상태", 18f, C.GOLD, true)
                val p = permsOk()
                label((if (p) "✅" else "⚠️") + " 권한 (마이크 · 캘린더 · 알림 · 위치 · 연락처)")
                if (!p) btn("권한 허용하기") { requestPermissions(perms, 1) }

                val l = listenerOk()
                label((if (l) "✅" else "⚠️") + " 알림 읽기 (카톡 · 문자 일정 감지)")
                if (!l) {
                    label("켜지지 않으면: 아래 '앱 정보'에서 오른쪽 위 ⋮ → '제한된 설정 허용'을 먼저 눌러 주세요.", 13f, C.DIM)
                    btn("알림 읽기 허용하러 가기") { open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                }
                if (!l) btn("앱 정보 열기 (제한된 설정 허용)") { appDetails() }

                if (WakeService.ENABLED && pr.wakeOn) label((if (WakeService.running) "✅" else "⚠️") + " “헤이 " + pr.lunaName + "” " + (if (WakeService.running) "듣는 중" else "꺼져 있어요 (앱을 다시 열면 켜져요)"))

                val b = batteryOk()
                label((if (b) "✅" else "⚠️") + " 배터리 제한 없음 (백그라운드 유지)")
                if (!b) btn("배터리 제한 풀기") {
                    open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                }

                val k = pr.apiKey.isNotBlank()
                label((if (k) "✅" else "⚠️") + " Gemini 키")
                if (!k) label("설정에서 키를 넣어야 질문 답변과 일정 감지가 돼요.", 13f, C.DIM)
            }

            card {
                label("최근 감지한 일정", 18f, C.GOLD, true)
                val evs = Store.events(this@MainActivity).take(8)
                if (evs.isEmpty()) label("아직 없어요. 카톡이나 문자로 약속이 오면 여기에 나타나요.", 14f, C.DIM)
                for (e in evs) {
                    val st = when (e.status) {
                        "saved" -> "✅ 저장됨"
                        "ignored" -> "무시함"
                        "deleted" -> "🗑️ 삭제함"
                        else -> "⏳ 대기 중"
                    }
                    label(e.title + " · " + Fmt.when_(e.start, e.allDay), 15f, C.TEXT, true)
                    label(st + (if (e.who.isNotBlank()) " · 👤 " + e.who else "") + (if (e.location.isNotBlank()) " · 📍 " + e.location else "") + "\n" + e.source.take(60), 13f, C.DIM)
                    if (e.status == "pending" && e.action != "cancel") {
                        btn("이 일정 저장") { ActionReceiver.save(this@MainActivity, e); render() }
                        btn("무시") { e.status = "ignored"; Store.putEv(this@MainActivity, e); Notifier.cancel(this@MainActivity, e.id); render() }
                    }
                }
            }

            card {
                label("메모 · 할 일 · 장보기 · 예약한 알림", 18f, C.GOLD, true)
                val notes = Notes.all(this@MainActivity)
                val rems = Notes.reminders(this@MainActivity).filter { it.at > System.currentTimeMillis() }
                if (notes.isEmpty() && rems.isEmpty()) label("아직 없어요. “메모해 줘”, “장 볼 거에 우유 추가”처럼 말해 보세요.", 14f, C.DIM)
                for (k in listOf(Notes.SHOP, Notes.TODO, Notes.MEMO)) {
                    val l = notes.filter { it.kind == k }
                    if (l.isEmpty()) continue
                    label(Notes.kindName(k), 15f, C.TEXT, true)
                    for (n in l) btn("✕  " + n.text) { Notes.removeId(this@MainActivity, n.id); render() }
                }
                if (rems.isNotEmpty()) label("예약한 알림", 15f, C.TEXT, true)
                for (r in rems) btn("✕  " + Fmt.when_(r.at, false) + " · " + r.text) { Notes.removeReminder(this@MainActivity, r.id); render() }
            }

            card {
                label("기록", 18f, C.GOLD, true)
                label("지금까지 읽은 메시지: " + Store.msgCount(this@MainActivity) + "개 (휴대폰 안에만 저장)", 14f, C.DIM)
                btn("📜 루나가 본 알림 기록") { startActivity(Intent(this@MainActivity, LogActivity::class.java)) }
                btn("☀️ 아침 브리핑 미리 듣기") { brief(false) }
                btn("🌙 저녁 브리핑 미리 듣기") { brief(true) }
            }
        }
    }

    private fun brief(evening: Boolean) {
        Thread {
            val t = try { Brain.briefing(applicationContext, evening) } catch (e: Exception) { "브리핑을 만들지 못했어요." }
            runOnUiThread {
                val i = Intent(this, ListenActivity::class.java)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                i.putExtra("say", t)
                startActivity(i)
            }
        }.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        render()
    }
}
