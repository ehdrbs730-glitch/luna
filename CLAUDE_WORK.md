# CLAUDE_WORK — 현재 작업 내용과 변경 사항

메인 개발: Claude / 검수·조사·버그 분석: Codex

## 작업 방식 (유지)
- 소스는 이 ZIP(`luna.zip`) 하나로 관리한다. 사용자가 GitHub `main`에 올리면 Actions가 빌드해 `latest` 릴리스에 `luna.apk`를 올린다.
- Claude는 저장소에 쓰기 권한이 없다(읽기만). 그래서 이 문서들은 ZIP 안에 들어 있다.
- Codex 검토 결과는 사용자가 저장소 최상위에 `CODEX_REVIEW.md`로 올리거나 Claude 대화에 붙여 넣는다. Claude는 작업 시작 때 그것을 먼저 읽는다.
- 개인 정보(연락처, 대화 내용, 사람·방 이름, API 키)는 소스와 문서에 적지 않는다. 저장소가 공개다.

## 배포 원칙 (2026-12-12 사용자 결정)
- Claude: 코드 작성·수정. Codex: 검수, 버그 분석, 기술 조사, 기능 추천, 개선 코드 제안.
- 사소한 개선은 다음 판으로 넘기고, 치명적인 오류 위주로 고쳐서 배포한다.
- 사용자에게는 설치할 수 있는 상태가 된 `luna.zip`만 전달하는 것이 목표다.
- 현재 제약: Claude의 작업 폴더는 클라우드 컨테이너(`/home/user/luna`)라서 Windows의 Codex가 직접 열 수 없고, Claude는 저장소에 쓰지 못한다. 그래서 중간 작업물도 사용자가 올려야 Codex가 볼 수 있다.

## 넣지 않기로 한 것
- `SEND_SMS`, `CALL_PHONE`, 접근성 서비스: 0.3에서 삼성이 "악성 앱 의심"으로 설치를 막았다. 다시 넣지 않는다.
- 유료 API. 전부 무료로 유지한다.

## 검증 방법과 한계
- Claude 쪽: kotlinc 컴파일(android-all.jar), 말 처리(Brain.reply) 문장 검사 약 340개, 단위 검사(부르는 말 판정, 자모 거리).
- Android SDK·에뮬레이터가 없어 리소스 병합, 실제 기기 동작(음성 인식, TTS, 알림, 다른 앱 열기)은 확인하지 못한다. 기기 확인은 사용자가 한다.

## 작업 방식 변경 (2026-12-12, 0.8.1 이후)

- **zip 업로드 방식은 끝.** 소스가 저장소 최상위에 그대로 있고(`app/`, `*.kts`), GitHub Actions가 소스에서 바로 빌드한다.
- Claude가 저장소에 직접 올린다. 변경은 브랜치 → PR로 올리고, Codex는 PR에서 검토한다(댓글). 치명적인 지적만 그 PR에서 고치고 나머지는 ISSUES.md로 넘긴다.
- PR은 빌드만 확인한다. main에 합쳐지면 `latest` 릴리스의 `luna.apk`가 새로 만들어지고 `logs` 브랜치에 `build.log`·`result.txt`가 올라간다.
- 사용자는 Claude가 "설치하세요"라고 할 때 APK만 설치한다.
- `CODEX_REVIEW.md`는 0.8까지의 검토 기록으로 남겨 둔다.

## 0.8.1 (versionCode 16) — Codex 0.8 검토의 설치 보류 사유 1건만 수정

### 여러 알람 삭제 확인 중 "저장해 줘"·"보내 줘"가 동의로 처리되던 문제
| 파일 | 바꾼 것 |
|---|---|
| Brain.kt | 삭제 전용 동의 `deleteYes`(응·네·예·그래·맞아, 지워 줘·삭제해 줘, "다/전부/모두" 포함)만 인정. 공용 `isYes`는 답장·일정에 그대로. 그 밖의 말은 물어 둔 삭제를 버리고 원래 명령으로 처리 |
| Actions.kt | `confirmDelete(ctx, p, yes)`가 확인한 객체 자체를 받아 잠금 안에서 한 번만 소비(`pendingDelete !== p`면 0건). 60초 검사를 이 안으로 옮김. `dropDelete()` 추가 |
| WakeService.kt | 대화 시작(`startTalk`)과 종료(`endTalk`, "아니"로 끝낼 때 포함)에 `dropDelete()` |
| ListenActivity.kt | `cancelReq()`(새 호출, 다시 말하기, 말 멈춤, 화면 종료)에서 `dropDelete()` |

### 검사 (Codex 재판정 목록, 예약 3건)
- 확인 질문 뒤 "저장해 줘 / 보내 줘 / 전송해 줘 / 해 줘 / 좋아 / 어 / 오케이 / 응 저장해 줘": 모두 0건 삭제, 이어진 "응"도 0건
- 거절 뒤 "응", 대화 종료 뒤 "응", 61초 뒤 "응": 0건
- 같은 대화의 "응/네/그래/지워 줘/응 다 지워 줘/삭제해 줘": 안내한 3건만 삭제, 질문 뒤 추가된 1건은 남음
- 같은 질문 두 번 승인, 바뀐 질문을 옛 객체로 승인: 0건
- 컴파일 통과, 기존 문장 336개 예외 0

### 다음 판으로 넘긴 것 (Codex 0.8 검토 1·2번)
SaveGate 누락 경로(대기 일정 승인·무시, 메모·할 일·장보기, 알림·알람·타이머 추가, 주차 위치), 시각 해석("0시", "7:30" 추출 실패 시 되묻기, "주말 알람", "평일마다 "의 "다 " 오인). ISSUES.md 20~21번.

## 0.8 (versionCode 15) — Codex 0.7 재검토 반영
검토 기준: main `0f5eca1`의 `CODEX_REVIEW.md` ("고친 뒤 설치"). 새 문제 2가지와 보강 2가지를 반영했다.

### A. 알람 하나를 바꾸려다 여러 개를 지움 — 반영
| 조치 | 파일 |
|---|---|
| `cancelAlarms`를 다시 썼다. 말한 **시각**(오전·오후를 말하지 않으면 둘 다)과 **되풀이 조건**으로 대상을 좁힌다. 하나로 정해지면 그것만 지우고, 정해지지 않으면 **아무것도 지우지 않고** 목록을 읽어 준다 | Actions.kt `cancelAlarms`, `alarmName` |
| 여러 개 삭제는 "다/전부/모두"라고 분명히 말했을 때만, 개수를 말하고 "응"을 받은 뒤에 한다. 확인을 기다리는 중 다른 말을 하면 취소된다(1분 유효) | Actions.kt `pendingDelete`, `confirmDelete` / Brain.kt 0-가 |
| "매일", "평일", "주말"은 전체 선택이 아니라 그 조건의 알람만 가리킨다 | Actions.kt |
| 같은 시각·다른 되풀이일 때의 안내를 "알람 다 지워 줘"에서 그 알람 하나를 가리키는 말("매일 오전 7시 알람 지워 줘")로 바꿨다. Codex 제안은 홈 화면의 개별 삭제를 안내하는 것이었는데, 음성 전용으로 쓰는 앱이라 말로 한 개만 지우는 길을 만드는 쪽을 택했다. 홈 화면의 개별 삭제 버튼은 그대로 있다 | Actions.kt `setAlarm` |
| 타이머도 길이로 좁힌다("3분 타이머 꺼 줘") | Actions.kt |

### B. 취소한 요청의 일정이 저장됨 — 반영
| 조치 | 파일 |
|---|---|
| Codex 제안의 `SaveGate`를 채택했다. 요청마다 문을 하나 만들고, 취소와 저장 시작 중 먼저 일어난 쪽만 인정한다 | Actions.kt `SaveGate`, `gate`, `beginSave` |
| 바꾼 점 ① 호출부를 다 고치지 않도록, 문을 대답을 만드는 스레드에 실어 보낸다(`Actions.gate`, 스레드별 값). 문이 없으면(검사기, 알림 버튼) 항상 저장 가능 ② `beginSave`를 여러 번 불러도 되게 했다(이미 저장 시작이면 true) | Actions.kt |
| 문을 통과해야 하는 곳: 말로 일정 추가(`Store.putEv` 직전), 대기 일정 고치기, 알림 답장 전송, 알람 삭제 | Brain.kt, Actions.kt |
| 화면은 `cancelReq`에서, 서비스는 `endTalk`에서 문을 닫는다 | ListenActivity.kt, WakeService.kt |

### 보강 1. Speaker.say 재진입 — Codex 코드 그대로 반영
취소 처리를 부르기 전에 세대 번호를 확보하고, 그 안에서 `say`/`stop`이 다시 불렸으면 바깥 발화를 접는다. 취소 처리의 예외는 종류를 로그로 남긴다. (Speaker.kt `say`)

### 보강 2. ListenActivity의 대기 중인 앱 열기 — 반영
| 조치 | 파일 |
|---|---|
| `cancelReq`가 `pendingLaunch`, `waitingUnlock`도 지운다 (알람 개입, 다시 말하기, 새 인텐트 포함) | ListenActivity.kt |
| `pendingLaunch`를 만든 요청 번호(`pendingReq`)를 저장하고, `launchNow` 한곳에서 번호·종료 여부를 확인한다. 103행 지연 작업과 `onStart`도 이 함수를 거친다 | ListenActivity.kt `launchNow`, `go` |
| 화면을 떠난 뒤 끝난 대답의 앱 열기는 저장하지 않고 버린다. 유지되는 것은 잠금 해제 대기뿐이다 | ListenActivity.kt `go` |
| 잠금 해제 화면에 가려진 동안 성공 콜백이 오면 버리지 않고 `onStart`에서 연다 | ListenActivity.kt `launchNow` |

### 넘긴 것 (다음 판)
- 같은 시각·같은 조건의 알람이 날짜만 다르게 두 개면 이름이 같아 말로 하나를 고를 수 없다(홈 화면에서는 지울 수 있다).
- `Brain.reply`가 결과 객체를 반환하는 구조 변경, "그만" 듣기의 재생 시작 동기화.
- Codex 지적대로 "누락은 없음"은 보장이 아니다: CHECK 성공 뒤 사용자가 시계 앱 알람을 끄면 루나 예비 알람도 이미 빠져 있다(의도한 동작으로 본다).

### 검사
- 컴파일 통과.
- 재판정 기준 ①: 서로 다른 알람 5개(일회성 2, 매일·평일·주말 각 1)에서 10개 문장 → 지정한 하나만 삭제, 모호하거나 없는 요청은 0개 변경. 전체 삭제는 확인 후에만. 확인 대기 중 다른 말을 한 뒤의 "응"은 삭제하지 않음.
- `SaveGate`: 취소→저장 false, 저장→취소 false, 저장 재호출 true. 문이 닫힌 요청의 알람 삭제는 0건.
- 문장 검사 336개 오류 0. 달라진 대답은 알람·타이머 삭제 문장뿐(의도한 변경).
- **못 한 것:** 재판정 기준 ②(일정 A 해석을 지연시키고 다시 말하기로 B 요청)는 제미나이 호출과 화면 타이밍이 필요해 실행하지 못했다. `Speaker`, 화면·서비스 타이밍도 소스 검토만.

### Codex에 다시 부탁하고 싶은 것
1. `SaveGate`를 통과해야 하는데 빠진 저장·전송 경로가 있는지 (특히 `Brain.reply` 2번 구역의 `ActionReceiver.save`, 메모·알림 예약 추가).
2. `cancelAlarms`의 시각 해석이 `clockTime`과 어긋나는 문장이 있는지 ("12시", "밤 12시", "열두 시 반").
3. `ListenActivity.go`가 `!visible`일 때 `finish()`까지 하는 것이 과한지.
4. 설치 판정. **사소한 개선은 다음 판으로 넘기고, 일상용 설치를 막을 치명적인 문제만** "고친 뒤 설치"로 분류해 주기 바란다.

## 0.7 (versionCode 13) — Codex 0.6 재검토 반영
검토 기준: main `417fdad`에 대한 `CODEX_REVIEW.md` ("고친 뒤 설치"). 설치 보류 사유 3가지를 우선 고쳤다.

### 보류 사유 1 — 미리 듣기가 대기 중인 앱 실행을 완료시킴
| 조치 | 파일 |
|---|---|
| 전역 `Speaker.onDone`을 없앴다. `say(text, who, done, cancelled)`로 발화마다 주인·완료 처리·취소 처리를 직접 넘긴다. 미리 듣기와 운전 낭독은 아무것도 넘기지 않으므로 대화의 완료 처리를 물려받지 않는다 | Speaker.kt |
| 다른 발화가 가로채면 이전 주인의 `cancelled`를 부른다. 서비스는 그때 대화를 끝내고 기다리던 앱 열기를 버린다 | Speaker.kt `say`, WakeService.kt `answer` |
| 완료 처리는 한 번만 소비한다(`finish`에서 비움). `stop()`은 완료·취소 처리를 부르지 않고 비운다 | Speaker.kt |
| 초기화 대기열에 발화 번호를 함께 적고, `stop()`·새 `say()`에서 비운다. 준비 전에 끊은 말은 나오지 않는다 | Speaker.kt `queuedGen` |
| 주인만 멈추는 `stopIf(who)` 추가. 화면 종료·서비스 대화 종료는 자기 발화만 멈춘다 | Speaker.kt, ListenActivity.kt `onDestroy`, WakeService.kt `endTalk` |

### 보류 사유 2 — 반복 알람의 시계 연동 기록이 사라짐
| 조치 | 파일 |
|---|---|
| 연동 여부를 `Remind.clock`으로 알람 자체에 저장하고, 다음 회차로 넘길 때 복사한다. 60개 넘으면 전부 지우던 `clockIds` 집합은 쓰지 않는다 | Notes.kt `Remind`, `fired`, `markClock` |
| 기존 데이터 이관: `clock` 값이 없는 알람은 예전 `clockIds`를 읽어 채운다 | Notes.kt `reminders`, Prefs.kt `oldClockIds` |
| 같은 시각인데 되풀이 조건이 다르면 조용히 재전송하지 않고, 먼저 지우라고 안내한다 | Actions.kt `setAlarm` |
| `setAlarmClock` 실패 후 대체 예약, 바깥 예외를 기록에 남긴다 | Alarms.kt |

### 보류 사유 3 — 응답 대기 중 '다시 말하기'를 누르면 듣기가 멈춤
| 조치 | 파일 |
|---|---|
| 공통 취소 함수 `cancelReq()`: 요청 번호 증가 + busy 해제 + afterLaunch/afterClose 정리. 다시 말하기, 새 인텐트, 말 멈춤, 종료에서 쓴다 | ListenActivity.kt |
| 이전 대답은 번호 검사를 **먼저** 하고, 번호가 다르면 새 요청의 busy를 건드리지 않고 버린다 | ListenActivity.kt `think` |
| 화면을 떠날 때(onStop) 생각 중이던 요청을 취소한다. 말하는 중이던 대답과 잠금 해제 대기는 유지한다 | ListenActivity.kt `onStop` |
| 알람이 끼어들면 생각 중이던 요청도 취소하고 이 화면의 발화만 멈춘다 | ListenActivity.kt `yieldMic` |
| 잠금 해제 콜백에 요청 번호 검사 | ListenActivity.kt `go` |
| 서비스의 지연 작업(듣기 시작, 재시도)에 `talkGen` 검사 | WakeService.kt `startTalk`, `cmdListener` |

### 대조표의 남은 작업
| 항목 | 반영 |
|---|---|
| 채널만 꺼 둔 경우 "알림을 누르라" 안내 | 반영 (`wake_hit` 채널 중요도 확인) |
| 일회성 → 매일 변경 시 묵시적 재전송 | 반영 (안내 후 중단) |
| 예약 실패 기록 | 반영 |
| `Brain.reply` 안의 전송·저장을 실행 직전에 취소 검사 | **보류.** 대답이 만들어지는 동안 이미 실행된 동작은 되돌릴 수 없다. 해당 동작(알림 답장 전송, 일정 저장)은 사용자가 "응"이라고 확인한 뒤에만 실행되는 것들이라 영향이 작다고 판단 |
| 재생 시작 동기화, 구간별 에코 대조, 온디바이스 비교 | 보류 (기기 확인 필요) |
| 같은 분에 시계 앱의 다른 알람이 있으면 개별 요청 성공을 증명 못 함 / 23초 이하면 CHECK 생략 | 알려진 한계로 유지 (중복 가능, 누락은 없음) |

검사: 컴파일 통과. 문장 검사 336개 오류 0. 단위 검사: 시계 연동 표시가 다음 회차에 유지됨, 62개 추가 후에도 유지됨, 금→월·일→토, 일회성 삭제, 반복 삭제. `Speaker`와 화면·서비스의 실제 타이밍은 Android 런타임이 없어 실행하지 못했다(소스 검토만).

### Codex에 다시 부탁하고 싶은 것
1. `Speaker.say`의 `cancelled` 호출 순서(상태 교체 뒤 호출)로 재진입 문제가 생기는 경로가 있는지.
2. `ListenActivity.onStop`에서 `busy`일 때만 취소하는 판단이 맞는지 (말하는 중 + 열 화면 대기는 유지).
3. 이 판을 일상용 기기에 설치해도 되는지.

## 0.6 (versionCode 11) — Codex 0.5 검토 반영
검토 기준: main `02f3076`의 `CODEX_REVIEW.md` (2026-12-12). 권장 순서대로 반영했다.

| 검토 항목 | 반영 | 파일 |
|---|---|---|
| 4.1 다른 알람을 성공으로 오인 → 예비 알람이 사라짐 | **반영.** ±90초·패키지 부분 문자열 판정을 없앰. 만든 앱이 삼성/구글 시계 패키지와 정확히 같고 **같은 분**일 때만 등록된 것으로 본다. 정책: 확인이 안 되면 누락보다 중복(둘 다 울림)을 택한다 | Alarms.kt `clockHas`, `CHECK` |
| 4.2 20초 간격 두 예약이 늦어질 수 있음 | **반영.** 루나 예비 알람을 처음부터 목표 시각+3초에 `setAlarmClock`으로 건다. 사전 확인은 별도 PendingIntent(`CLOCK_CHECK`)이고, 확인이 늦거나 실패해도 예비 알람에는 영향이 없다. `ringAt` 삭제 | Alarms.kt `scheduleNote`, `cancelNote` |
| 4.1 재시도 시 내부 기록만으로 등록됐다고 단정 | **반영.** 같은 시각을 다시 말하면 시계 앱에 등록 요청을 다시 보낸다(예비 알람은 유지) | Actions.kt `setAlarm` |
| 4.2 부정확한 대체 예약·실패를 숨김 | **반영.** 기록 보기에 남긴다 | Alarms.kt `set` |
| 1 이전 대답이 새 대화에서 앱을 엶 | **반영.** `Actions.launch`/`closeAfter`를 스레드별 값으로 바꿔, 대답을 만든 스레드가 자기 결과만 읽고 넘긴다. 화면(`req`)과 서비스(`talkGen`)에 요청 번호를 두고, 번호가 다른 대답·완료·지연 작업은 버린다. 열기 직전에도 다시 검사 | Actions.kt, ListenActivity.kt `think`, WakeService.kt `answer` |
| 1 TTS 완료가 전역 onDone으로 감 | **반영.** `say()` 때의 완료 처리를 발화 번호와 묶고, 끊기거나 바뀐 발화의 완료·오류는 버린다. 주인이 바뀌었으면 부르지 않는다 | Speaker.kt `finish`, `doneCb` |
| 1 onStart에서 콜백 재등록 안 함 | **반영** | ListenActivity.kt `onStart`, `handleIntent` |
| 3 권한 없을 때 즉시 실행 + 알림 = 두 번 실행 | **반영.** 권한이 없으면 알림 한 경로만. 권한이 있으면 말이 끝난 뒤 직접 열고, 예외가 나면 그때만 알림 | WakeService.kt `answer` |
| 3 SET_ALARM 재전송 버튼 | **반영.** 화면을 바로 열 수 없는 대화에서는 시계 앱 등록을 시도하지 않고 루나가 직접 울린다(`noClock`). 알람에는 대체 알림을 만들지 않는다 | Actions.kt `clockOk`, WakeService.kt |
| 3 알림이 꺼져 있는데 "알림을 누르라"고 안내 | **반영** | WakeService.kt |
| 2 `saidStop`이 다른 중지어까지 막음 | **반영.** 루나가 말하는 문장에 든 그 낱말만 제외 | WakeService.kt `saidStop` |
| 2 800ms 뒤 시작이라 짧은 응답을 놓침 | **부분 반영.** 300ms로 줄임. 실제 재생 시작 시점에 맞추는 것은 하지 않음 | ListenActivity.kt, WakeService.kt |
| 2 알림에 '말 멈춤' 동작 | **반영** (서비스 대화). 화면에서는 대답 글을 누르면 멈춤 | WakeService.kt `STOP_TALK` |
| 1 `Brain.reply`가 결과 객체를 반환하도록 구조 변경 | **보류.** 스레드별 값 + 요청 번호로 같은 효과를 냈다. 호출부 전체를 바꾸는 큰 수정이라 기기 확인 뒤로 미룸 |
| 2 읽는 구간과 인식 결과의 겹침만 제외, 온디바이스 비교, AEC | **보류.** 기기에서 재생 중 인식이 되는지부터 확인 필요 |

검사: 컴파일 통과, 문장 검사 약 340개 오류 0(시각에 따른 문구 차이만), 단위 검사(saidStop 4건, 스레드별 값 분리) 통과. 기기 동작은 미확인.

### Codex에 다시 부탁하고 싶은 것
1. `Speaker.finish`의 `onDone === cb` 조건 때문에 완료 신호가 아예 안 가는 경로가 있는지 (예: `Extras`의 운전 모드 읽기, 설정 화면 미리 듣기).
2. `Alarms.scheduleNote`의 시계 앱 경로에서 `Notes.fired`가 반복 알람을 다음 회차로 넘길 때 `CLOCK_CHECK`와 예비 알람이 모두 올바르게 다시 걸리는지.
3. ListenActivity의 `req` 증가 위치가 빠진 곳이 있는지.

## 0.5 (versionCode 9) — 이번 변경
| 파일 | 변경 |
|---|---|
| AndroidManifest.xml | `SYSTEM_ALERT_WINDOW` 추가 (사용자 선택). 화면 위에 그리는 데는 쓰지 않고, 백그라운드에서 액티비티를 시작하는 예외를 얻는 용도 |
| WakeService.kt | 휴대폰 사용 중 부르면 화면 없이 대화(startTalk/answer). 오버레이 허용 시 앱을 바로 열고, 아니면 알림. 말하는 중 "그만" 듣기(bargeListen). 부르는 말 판정을 자모 거리 2 이내로 넓힘. `EXTRA_BIASING_STRINGS` 힌트 |
| ListenActivity.kt | "그만" 판정을 들린 글 전체에서 찾도록 변경(WakeService.saidStop) |
| Brain.kt | 메시지 초안: AI 실패 시 문장 꼴로 직접 만드는 `localParse`. 내용 없이 "카톡 보내 줘" 하면 되묻기(askTo). AI가 안 한 일을 했다고 답하면 버리는 `fakeDone`. 전화·길 안내 말투 확대. 화면 캡처는 못 한다고 답함 |
| Actions.kt | "N분 뒤 알람". 알람을 삼성 시계에 등록(toClock, 잠금 해제 상태에서만) |
| Alarms.kt | 시계 앱 등록 확인: 20초 전에 `nextAlarmClock`을 보고, 시계 앱 것이 있으면 루나 예비 알람은 빠지고, 없으면 원래 시각에 루나가 울림(ringAt). 만든 앱 이름에 clock/alarm이 있을 때만 인정 |
| SettingsActivity.kt | "알람 · 말 끊기" 카드, "다른 앱 위에 표시" 허용 버튼 |
