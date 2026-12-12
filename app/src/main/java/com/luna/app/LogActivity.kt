package com.luna.app

import android.app.Activity
import android.os.Bundle

/** 루나가 본 알림과 내린 판단을 보여 준다. 왜 알림이 안 왔는지 확인할 때 쓴다. */
class LogActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        screen {
            label("📜 알림 기록", 28f, C.TEXT, true)
            label("루나가 본 카톡 · 문자와, 그걸 보고 어떻게 판단했는지예요. 최근 150개까지, 이 휴대폰 안에만 남아요.", 13f, C.DIM)
            btn("새로 고침", true) { render() }
            val targets = NotifListener.replyTargets()
            card {
                label("지금 말로 답장할 수 있는 대화", 16f, C.GOLD, true)
                if (targets.isEmpty()) label("없어요. 카톡이나 문자 알림이 오면 여기에 나타나요.", 14f, C.DIM)
                else label(targets.take(12).joinToString(" · ") { it.name }, 14f, C.TEXT)
            }
            card {
                val logs = Store.logs(this@LogActivity)
                if (logs.isEmpty()) label("아직 기록이 없어요.", 14f, C.DIM)
                for (l in logs) label(l, 13f, C.TEXT)
            }
            btn("닫기") { finish() }
        }
    }
}
