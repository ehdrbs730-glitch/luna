고친 뒤 설치

# Luna 0.7 재검토 · 2026-12-12

[검토한 ZIP의 커밋 af956d8](https://github.com/ehdrbs730-glitch/luna/commit/af956d847aab12cfa9c0d892f2d57030bc86e35f) · versionCode 13 · [빌드 성공](https://github.com/ehdrbs730-glitch/luna/actions/runs/48936508005) · [지난 검토](https://github.com/ehdrbs730-glitch/luna/blob/69aaf894e63d6bf782e3ef2bb1de25d2daf96753/CODEX_REVIEW.md)

**지난 보류 사유 세 가지는 해당 코드 경로에서 모두 수정됐다.** 일상용 기기 설치는 아래 두 문제를 고친 뒤 권한다. 알람 하나를 바꾸려다 여러 개를 지울 수 있고, 취소한 요청이 캘린더에 남을 수 있다.

## 지난 보류 사유 대조

| 0.6 문제 | 0.7에서 확인한 변경 | 근거 파일과 줄 |
|---|---|---|
| 미리 듣기가 앱 실행을 완료함 | 발화마다 완료·취소 처리를 따로 받는다. 설정과 운전 낭독은 대화 콜백을 받지 않는다. finish는 호출 전에 콜백을 지우고 stop은 대기열도 비운다. | Speaker.kt 41–54, 80–83, 126–137, 253–260 · WakeService.kt 420–431 · SettingsActivity.kt 209 · Extras.kt 111 |
| 62번째 연동 시 이전 기록 소실 | Remind.clock을 저장하고 fired가 다음 회차에 복사한다. 연동 상태이면 NOTE와 CHECK를 다시 예약한다. 구버전 필드가 없을 때만 기존 집합을 참조한다. 구버전에서 이미 지워진 ID는 복원할 수 없다. | Notes.kt 94–109, 124–133, 154–161 · Prefs.kt 87–88 · Alarms.kt 97–113 |
| 응답 대기 중 다시 말하기가 막힘 | cancelReq가 busy와 대기 동작을 초기화한다. 늦은 응답은 요청 번호를 먼저 비교하므로 새 요청의 busy를 풀지 않는다. | ListenActivity.kt 113–118, 199–209, 288–313, 439–453 |

## 재검토 요청 1 · Speaker.say의 재진입

**현재 호출부에서 새 발화가 취소되는 경로는 발견하지 못했다.** 취소 콜백을 전달하는 곳은 WakeService.kt 430이다. 미리 듣기로 교체하면 Speaker.kt 128–132에서 새 owner가 null이 된 뒤 이전 서비스의 endTalk가 호출된다. WakeService.kt 359–366의 stopIf(this)는 주인이 달라 새 발화를 멈추지 않는다. 새 서비스 응답이라면 이전 talkGen이 달라 종료를 건너뛴다.

**권장 보강** — 향후 취소 콜백이 다시 say 또는 stop을 실행하면 바깥 say가 안쪽 발화를 덮을 수 있다. Speaker.kt 128–135에서 세대 번호를 콜백 전에 확보하고 아래처럼 검사한다. 기존의 뒤쪽 val g 선언은 제거한다.

~~~kotlin
val old = cancelCb
val g = ++gen
queue.clear()
doneCb = done
cancelCb = cancelled
owner = who
try { old?.invoke() } catch (e: Exception) { /* 오류 유형 기록 */ }
if (g != gen) return
~~~

검사할 때 A 취소 콜백에서 C를 발화하도록 한 뒤 B가 A를 교체하게 한다. C만 재생되고 완료 처리가 한 번만 실행돼야 한다.

## 재검토 요청 2 · ListenActivity.onStop

**응답 계산 중에만 취소하고 진행 중인 낭독과 명시적인 잠금 해제 대기를 유지하는 방향은 타당하다.** 다만 busy는 요청 계산 상태만 나타낸다. 숨은 화면에서 TTS가 끝나면 go가 pendingLaunch를 저장하고, 복귀 시 onStart가 이전 대상을 열 수 있다. 알람 개입으로 cancelReq를 호출해도 pendingLaunch와 waitingUnlock은 남는다. 잠금 해제 콜백 일부는 req를 비교하지만 103행 지연 작업과 onStart는 비교하지 않는다.

- **고칠 파일과 줄** — ListenActivity.kt 40–49, 62–65, 81–103, 113–118, 213–226, 241–265.
- **권장 수정** — 전체 요청 취소 시 pendingLaunch와 waitingUnlock도 지운다. 의도적으로 유지하는 잠금 대기는 요청 번호와 함께 저장한다. launchNow 직전에 요청 번호·화면 표시·종료 여부를 한곳에서 확인한다. 일반 홈 이동 후 돌아온 경우에는 오래된 앱 실행을 자동 재개하지 않도록 한다.
- **확인** — 앱 열기 안내 도중 홈 이동, 잠금 대기 중 알람 개입, 새 명령 후 잠금 해제를 각각 시험한다. 취소한 대상은 열리지 않고 유효한 잠금 대기만 한 번 실행돼야 한다.

## 재검토 요청 3 · 일상용 설치 전에 고칠 두 가지

### A. 알람 하나를 변경할 때 전체 삭제를 안내함

- **지적과 근거** — 같은 시각에 반복 조건이 다르면 재전송을 막은 것은 적절하다. 그러나 기존 반복 알람에는 “알람 다 지워 줘”를 안내한다. 사용자가 그대로 말하면 울리는 알람이 없는 경우 루나의 다른 예약까지 삭제된다. “매일”도 전체 선택으로 해석하며 시각은 필터에 사용하지 않는다. 삼성 시계의 외부 항목은 별도로 남을 수 있다.
- **고칠 파일과 줄** — Actions.kt 148–153, 210–224 · Brain.kt 484–489 · MainActivity.kt 127–128 · Notes.kt 174–176.
- **검사 결과** — 213행 정규식과 214행 선택 조건을 일회성 2개, 매일·평일·주말 각 1개에 따로 적용했다. “매일 알람 지워 줘”는 5개 전부, “7시 알람 지워 줘”는 시각과 무관하게 일회성 2개를 선택했다. 실제 기기에서 삭제하지 않았다.
- **권장 수정** — 우선 기존 개별 삭제 화면을 활용한다. 음성 삭제는 시각·반복 조건으로 대상을 좁히고 하나로 정해지지 않으면 삭제하지 않는다. 전체 삭제는 명시적 전체 요청에서만 개수를 읽고 확인받는다.

~~~kotlin
if (same.rep != rep) {
    return "같은 시각에 다른 반복 조건의 알람이 있어요. " +
        "루나 홈의 예약한 알림에서 해당 항목만 지운 뒤 다시 맞춰 주세요." +
        if (same.clock) " 시계 앱에 등록한 알람도 확인해 주세요." else ""
}
~~~

### B. 요청을 취소해도 음성으로 추가한 일정이 저장될 수 있음

- **지적과 근거** — 작업 기록의 “응이라고 확인한 뒤에만 실행”은 직접 일정 추가 경로에는 적용되지 않는다. Detector.fromSpeech의 네트워크 응답을 기다리는 동안 다시 말하기를 눌러도 이전 스레드는 Store.putEv와 ActionReceiver.save를 호출할 수 있다. 화면과 서비스의 요청 번호 검사는 Brain.reply가 반환한 뒤 실행된다.
- **고칠 파일과 줄** — Brain.kt 706, 745–753 · Detector.kt 113–116 · ActionReceiver.kt 14–24 · ListenActivity.kt 113–118, 439–451 · WakeService.kt 359–366, 376–388.
- **권장 수정** — 요청별로 취소와 저장 시작 중 하나만 먼저 확정하도록 한다. 화면과 서비스 모두 새 요청마다 아래 객체를 만들고 작업 스레드에는 그 객체를 직접 전달한다. cancelReq와 endTalk에서 해당 요청을 취소한다. 일정 해석과 중복 검사 후 첫 쓰기인 Store.putEv 직전에 beginSave를 호출한다. 이미 저장을 시작했다면 취소됐다고 안내하지 않는다.

~~~kotlin
class SaveGate {
    private enum class State { WAITING, CANCELLED, SAVING }
    private val state = java.util.concurrent.atomic.AtomicReference(State.WAITING)
    fun cancel() = state.compareAndSet(State.WAITING, State.CANCELLED)
    fun beginSave() = state.compareAndSet(State.WAITING, State.SAVING)
}
// Brain.reply의 직접 일정 추가 분기에서 요청별 gate 사용
// if (!gate.beginSave()) return "일정 저장을 취소했어요."
~~~

**설치 재판정 기준** — 서로 다른 알람 5개 중 지정한 하나만 삭제되고 모호한 요청은 0개를 변경해야 한다. 일정 A의 해석을 지연시키고 다시 말하기로 B를 요청했을 때 A의 내부 기록과 캘린더 삽입은 모두 0건, B만 1건이어야 한다. 저장 시작이 먼저 확정된 경우도 별도로 확인한다.

## 검토 범위

0.6과 0.7 소스 차이 및 CLAUDE_WORK.md를 대조했다. 줄 번호는 ZIP의 app/src/main/java/com/luna/app 기준이다. 알림 채널 차단 검사와 예약 실패 로그 추가도 확인했다. 시계 앱의 같은 분 알람만으로 개별 등록 성공을 확정할 수 없고, CHECK 성공 뒤 외부 알람을 끄면 예비 알람도 이미 빠져 있을 수 있다. 따라서 “누락은 없음”은 보장할 수 없다(Alarms.kt 19–23, 165–173 · Notes.kt 154–161).

갤럭시 실기기, Claude의 336개 문장 검사와 단위 검사는 직접 실행하지 않았다. Kotlin 예시는 적용 방향을 보여 주며 빌드 대상에는 포함하지 않았다.
