# 로그

프로덕션 로그는 Loki로 갑니다. **사고가 났을 때 로그만으로 무슨 일이 있었는지 재구성할 수
있어야** 합니다.

## 선언

```kotlin
private val log = LoggerFactory.getLogger(javaClass)
```

클래스 본문 최상단에 둡니다. **companion object에 두지 않습니다.** companion에서 `javaClass`가
`Foo$Companion`을 잡기 때문입니다. Spring 빈은 싱글턴이라 인스턴스 필드 비용이 없습니다.

## 메시지 형식

```kotlin
log.info("전사 세션 생성 완료: userId={}, noteId={}, sessionId={}", userId, noteId, sessionId)
```

한글 동사구 + `key={}` 쌍입니다. **SLF4J 플레이스홀더를 쓰고 문자열 보간(`"...$x"`)을 쓰지
않습니다.** 레벨이 꺼져도 문자열이 만들어지고, LogQL이 뽑아 쓸 `key=value`가 깨집니다.

`requestId`는 `MdcRequestFilter`가 자동으로 붙입니다. 메시지에 다시 넣지 않습니다.

## MDC 대상 식별자 — `userId`·`noteId`·`workspaceId`

OTel 에이전트가 MDC 를 통째로 Loki structured metadata 로 싣습니다(`trace_id`·`span_id` 는 에이전트가 따로 붙입니다). 그래서
MDC 에 대상 식별자가 있으면 메시지에 그 키를 안 적은 줄도 `| noteId="…"` 로 한 노트의 타임라인에 들어옵니다.

| 경로 | 누가 싣나 |
|---|---|
| REST 요청 | `LogContextInterceptor` — 인증 주체 `userId`, 경로 변수 `noteId`·`workspaceId`. 경로 `{userId}` 는 대상이라 안 싣습니다 |
| 요청에서 제출한 실행기 작업 | `MdcTaskDecorator` 가 제출 시점 MDC 를 복사합니다 |
| 큐·스케줄러·가상 스레드처럼 요청 밖에서 한 노트를 처리하는 자리 | 처리 단위를 `withLogContext(LogContext.NOTE_ID to …) { }` 로 감쌉니다. 지금 큐 소비자·화자 분리 조립과 결과 수신·전사 세션 생애가 감쌉니다 |

**`MDC.put` 만 하고 두지 않습니다.** 스레드가 재사용돼 다음 작업 줄에 남의 노트가 붙습니다. `withLogContext` 는 들어오기 전 값으로
되돌립니다. 가상 스레드는 MDC 를 물려받지 않으니 스레드 안에서 감쌉니다. 메시지의 `key=` 는 그대로 둡니다 — 대시보드가 읽습니다.

## INFO — 재구성할 수 있게

기준은 이 로그만 보고 사용자 한 명의 요청을 처음부터 끝까지 따라갈 수 있는가입니다.

| 남깁니다 | 안 남깁니다 |
|---|---|
| 도메인 상태 전이 (회의 시작·종료, 세션 생성·완료, 분석 접수) | 단순 조회 — 부피만 늘고 재구성에 안 쓰입니다 |
| **외부 호출 경계** — 나갈 때와 돌아올 때, 소요 ms와 상태 코드 | 루프 안쪽, 프레임 단위 |

**외부 호출을 반드시 남깁니다.** 프로덕션이 깨진 자리가 전부 거기이고, 경계 로그가 없으면
100% 실패하는 동안에도 로그가 0줄이라 깨진 줄을 모릅니다.

## WARN·ERROR

| 레벨 | 언제 |
|---|---|
| `WARN` | 되돌릴 수 있는 이상 — 재시도, 폴백, 레이트 리밋, 만료 정리 |
| `ERROR` | 사람이 봐야 하는 것 — 예상 못 한 실패 |

**스택트레이스는 예상 못 한 실패에만 붙입니다.** 예상된 4xx와 인증 거절은 메시지만 남깁니다.
정상 흐름이고, 스택을 붙이면 부피가 몇십 배로 늘어납니다.

## 안 남기는 것

기준은 **사고를 재구성하는 데 필요한가, 아니면 그 사람이 누구이고 무엇을 썼는지를 드러내는가**
입니다. 앞이면 남기고, 뒤면 안 남기고, 둘 다면 대체합니다.

| | 무엇 |
|---|---|
| 남깁니다 | TSID 식별자(`userId`·`noteId`), 상태·오류 코드, 소요 ms, 개수 |
| 대체합니다 | 값 대신 길이나 개수 — `idLength={}`, `count={}` |
| 안 남깁니다 | 토큰·시크릿·크리덴셜, 요청·응답 본문, 사용자가 쓴 글(전사·채팅·제목), 이메일 주소와 사람 이름 |

**부분만 찍는 것도 안 남기는 쪽입니다.** 앞 몇 글자를 자르거나 한 줄만 넣어도 그것이 사용자가
쓴 글이면 같습니다. 재구성에 필요한 것은 대개 값이 아니라 "있었나·몇 개였나"입니다.

## 예외가 데리고 들어오는 것

로그 인자에 예외를 그대로 넘기면 그 예외가 들고 있는 것이 같이 나갑니다. 넘기기 전에 무엇을
안고 왔는지 봅니다.

- 외부 응답 본문이나 요청 페이로드를 필드나 메시지로 안고 올라온 예외
- 스택을 붙이는 예외. cause 체인에 외부 응답이 통째로 실려 있을 수 있습니다

안고 있는 것이 위 표의 "안 남깁니다"면 예외를 통째로 넘기지 말고 필요한 것만 뽑습니다 —
상태 코드, 예외 이름, 소요 시간.

## 키 이름

로그 키만 통일합니다. 도메인 필드명·변수명은 바꾸지 않습니다.

| 개념 | 키 | 비고 |
|---|---|---|
| 예외 | `exception` | `it.javaClass.simpleName`. `errorType`을 쓰지 않습니다 |
| 사유 코드·enum | `reason` | 예외 메시지(`e.message`)를 `reason`으로 쓰지 않습니다 |
| 행위자 사용자 | `userId` | `actorUserId`·`adminUserId`·`inviterUserId`·`by`·`connectedByUserId`를 쓰지 않습니다 |
| 대상 사용자·게스트 | `targetUserId`·`targetGuestId` | |
| 소요 시간 | `elapsedMs` | 구간은 `xxxElapsedMs`. `durationMs`·`totalMs`를 쓰지 않습니다. 시험이 `elapsedSeconds`를 단언하는 곳은 그대로 둡니다 |
| 재시도 회차 | `attempt` | 1부터 |
| 개수 | `count`·`xxxCount` | 목록 전체를 찍지 않습니다 |
| 구간 | `fromSeq`·`toSeq` | 쌍으로 |
| 스트림 레코드 | `recordId` | |
| outbox 이벤트 | `eventId` | |
| 요청 경로 | `uri` | |
| 저장소 객체 | `objectKey` | |
| 원인 예외 | `causeException` | cause의 클래스 단순명 |
| 외부 응답 구조 필드 | `statusCode`·`errorCode` | 외부 요청 ID는 `awsRequestId`처럼 출처를 붙입니다. 우리 `requestId`는 MDC입니다 |

## 메시지 어휘

`<대상> <동작> 완료`(상태 전이), `<대상> <동작> 실패`(실패), `건너뜀`(스킵) + `: key={}`의 명사형입니다.
예상된 이상(도메인 예외·거절)은 `… 거절`·`… 무시`, 예상 못 한 것은 `… 실패`입니다. 같은 사건에는 같은 동사를 씁니다.
후속 조치 설명은 로그에 넣지 않습니다.

| 안티패턴 | 이렇게 |
|---|---|
| `"초대를 보냈습니다 — 재시도 예정"` (합쇼체·대시·후속 설명) | `"초대 이메일 발송 완료: invitationId={}"` |
| `"세션 만료한다"` (해라체) | `"세션 만료 완료: sessionId={}"` |
| `"요약 실패 (재시도)"` (괄호 부연) | `"요약 실패: noteId={}, attempt={}"` |
| `"Sync failed: noteId={}"` (영어 필드명·문장 섞기) | `"동기화 실패: noteId={}"` |
| `"실패: {}"`, `e.message` (보간·메시지 전달) | `"… 실패: exception={}"`, `e.javaClass.simpleName` |

## 예외 로그

| 상황 | 레벨 | 형태 |
|---|---|---|
| 예상된 이상 (폴백·재시도·도메인 거절) | `WARN`·`INFO` | `exception=클래스명`만. 예외 객체를 넘기지 않습니다 (스택 없음) |
| 외부 연동·SDK 예외 | `WARN` | `statusCode`·`errorCode`·`awsRequestId` 같은 구조 필드만 뽑습니다 |
| 예상 못 한 실패 | `ERROR` | 예외 객체를 마지막 인자로 넘겨 스택을 붙입니다. 외부 응답·요청 본문을 안고 오는 예외면 넘기지 않습니다 |
| 로그하고 다시 던짐 | | 한 지점만 로그합니다 (중복 금지) |

표준 예는 `SesEmailSender.logFailure`입니다. `AwsServiceException`은 `statusCode`·`errorCode`·`awsRequestId`,
`SdkException`은 `exception`·`causeException`만 `WARN`으로 남깁니다. SES 거부 메시지에 수신자 이메일이 들어갈 수 있어 예외를
통째로 넘기지 않는 것입니다. 메일 발송 실패는 sender 한 곳만 남기고(`referenceId`·`recipientId`로 도메인 행을 찾습니다), 소비자는
지표만 세고 다시 던집니다. 큐 처리 실패 줄은 `SqsMessageListener` 한 곳이 남깁니다 — 메일 거절은 안 남기고, SDK·DB 예외는 `WARN`(`exception`), 그 밖은 `ERROR` + 스택입니다. spring-cloud-aws 의 `Error processing message` 는 `application.yml` 에서 끕니다.

## 폴링·스케줄러

| 대상 | 규칙 |
|---|---|
| 성공 | 처리 건수가 0이 아닐 때만 `INFO` 한 줄 요약(`count`). 항목별 루프 `INFO` 금지 |
| 실패 | 같은 실패가 반복되면 억제합니다. `TranscriptionDrainScheduler`·`FailStaleAgentChatTurnsService`의 `lastFailure` 방식을 같은 형태로 각 지점에 적용합니다 (공통 헬퍼를 만들지 않습니다) |
| 레벨 | 매 tick 반복되는 재시도 가능한 실패는 `ERROR`가 아니라 `WARN` |

## 레벨표 (HTTP 오류 응답)

| 경우 | 레벨 | 스택 |
|---|---|---|
| 인증·권한 거절 | `INFO` | 없음 |
| 예상된 4xx 도메인 예외 | `INFO` | 없음 |
| 5xx로 매핑한 예외 | `WARN` | 없음 |
| 매핑 누락으로 떨어진 500 | `ERROR` | 있음 |

## 로거 선언·공유

- `private val log = LoggerFactory.getLogger(javaClass)`를 클래스 본문 최상단에 둡니다. companion에 있으면 옮기며 로거 이름은 같게 유지합니다.
- `TranscriptionStreamHandler`의 로거를 5개 분할 클래스가 공유하는 것은 허용된 예외입니다. 로거 이름을 유지합니다.
- 동적 `atLevel`은 값으로 레벨이 갈릴 때만 씁니다.

## 운영 대시보드·알림이 의존하는 로그

**아래는 문구·키·로거 이름·레벨을 바꾸려면 Grafana 대시보드·알림을 먼저 확인하세요.**

| 대상 | 의존 |
|---|---|
| 로그 메시지 `전사 공백 기록`과 키 `kind=` | 대시보드가 `\|= "전사 공백 기록"`과 `regexp kind=(?P<kind>[a-z_]+)`로 읽습니다 |
| 로그 메시지 접두 `전사 부착: `과 키 `reason=`(소문자·밑줄 값)·`disconnectedMs=`(숫자) | 대시보드가 `\|= "전사 부착: " != "reason=initial"`과 regexp로 읽습니다. 문구·키·값 형식 모두 유지합니다 |
| 로그 메시지 `신규 가입 완료: `와 키 `userId=`·`userName=`·`provider=` | 운영 알림 규칙(Grafana → Slack)이 `\|= "신규 가입 완료"`로 읽습니다. **`userName`(구글 계정 이름) 포함은 사용자 요청에 따른 의도된 예외**입니다. 이메일·사진은 싣지 않습니다. 문구·키를 바꾸면 알림을 먼저 확인합니다 |
| 로그 메시지 `신규 워크스페이스 회의 시작: `과 키 `userId=`·`userName=`·`workspaceAgeDays=` | 운영 알림 규칙(Grafana → Slack)이 `\|= "신규 워크스페이스 회의 시작"`으로 읽습니다. **`userName`(구글 계정 이름) 포함은 사용자 요청에 따른 의도된 예외**입니다. 이메일·회의 제목·참석자 이름은 싣지 않습니다. 문구·키를 바꾸면 알림을 먼저 확인합니다 |
| 로그 메시지 `문의 접수 완료: `와 키 `kind=`·`message=` | 운영 알림(Grafana → Slack)을 위해 **문의 본문 포함은 사용자 요청에 따른 의도된 예외(APP-1522)**입니다. 저장 원문을 바꾸지 않고 개행·제어문자와 Slack 특수 문자를 이스케이프한 단일 줄을 싣습니다. 이름·이메일 필드는 추가하지 않습니다. |
| 로그 메시지 `회원 탈퇴 완료: `와 키 `userId=`·`reasonCode=`·`accountAgeDays=`·`deletedWorkspaces=`·`leftWorkspaces=`·`transferredWorkspaces=`·`hasDetail=` | 운영 알림 규칙 `heymoa 회원 탈퇴`(Grafana → Slack)가 `\|= "회원 탈퇴 완료"`로 읽고 키를 regexp 로 뽑아 메시지를 만듭니다(APP-1405). 이름·이메일·사유 자유 입력 본문은 싣지 않고 자유 입력은 유무(`hasDetail`)만 적습니다. 문구·키를 바꾸면 알림을 먼저 확인합니다 |
| 로거 이름 (`scope_name` = 클래스 정규화 이름, 예 `com.heymoa.transcription.*`)과 위 두 줄의 레벨 | 대시보드 쿼리 |
| `OutboundHttpLoggingInterceptor`의 외부 호출 시작·응답 줄 (`INFO`) | 시험 2개가 2줄을 단언합니다. 수정 금지 |
| `TranscriptionStreamHandler` 로거를 공유하는 5개 분할 클래스의 로거 이름 | 공유 유지 |
| 알림 규칙 `heymoa error logs` | `ERROR` 줄을 숫자·ID를 `*`로 치환한 메시지로 묶어 알립니다. `ERROR`→`WARN`으로 내리면 알림 대상이 줄고, `ERROR` 문구를 바꾸면 같은 오류가 새 묶음으로 한 번 더 울립니다. `ERROR` 문구는 민감정보·규약 위반일 때만 바꾸고 레벨을 바꾸면 보고합니다 |
| 로그 메시지 `결제 이상 감지: `(`ERROR`, `WatchBillingHandler`)와 `xxxCount=` 키 13개 | 결제 감시 tick(30초, 복구 tick 과 따로)이 밀린 일(대사 적체 `stalledRemoteTransactionCount` 포함)·수동 확인 대기·불변식 감사·상품 버전 변경 종료를 세어 하나라도 0 이 아니면 남깁니다(APP-1575, 대사 적체는 APP-1600). 알림 규칙 `heymoa error logs` 가 이 줄로 사람에게 닿는 것이 목적이라 레벨을 내리지 않습니다. 같은 건수는 인스턴스 수와 관계없이 `billing.watch.repeat-every`(1시간)에 한 번, 건수가 바뀌면 바로입니다. 건수만 싣고 식별자·금액·카드·빌링키는 싣지 않습니다 — 대상 행은 DB 에서 찾습니다 |
| 로그 메시지 `거래 수집 날짜 놓침: `(`ERROR`, `CollectTransactionsService`)와 키 `provider=`·`mode=`·`day=` | 거래 대사 수집이 한 번도 다 읽지 못한 날이 읽는 창(어제부터 `billing.collection.days`일) 밖으로 밀려나 더 읽지 않게 됐을 때 날 하나에 한 줄입니다(APP-1585). 알림 규칙 `heymoa error logs` 가 사람에게 닿게 하는 것이 목적이라 레벨을 내리지 않습니다. 날마다의 덜 읽음은 `WARN` `거래 수집 덜 읽음: `(`reason=`)과 지표 `billing.collection.day.results` 가 셉니다 |
| 결제 `WARN` 문구 일곱: `결제 승인 결과 불명: `(수동 확인으로 넘어간 것은 `manualReview=true` — 첫 전송 뒤 `billing.unknown-alert-after` 에 감시(`WatchBillingHandler`)가 세운 줄이다. 결과 반영(`ApplyChargeResultHandler`)의 줄과 같은 문구이고 처음 결과 불명이 될 때 한 번이며(APP-1687) 키 `reason=` 이 `PG_NOT_FOUND`(PG 가 없다고 답함)·`PG_RESULT_UNKNOWN`(물어보지 못함)을 가른다)·`결제 승인 자동 확인 종료: `(`ApplyChargeResultHandler`, 첫 전송 뒤 `billing.net-cancel-window`(1시간)가 지나도 확정되지 않아 자동 조회를 멈추고 수동 확인으로 둔 것, 첫 구매·갱신 모두(APP-1689), 시도마다 한 번, 키 `attemptId=`·`reason=`, APP-1687)·`결제 결과 모순 격리: `(`ApplyChargeResultHandler`), `결제 환불 거절 격리: `·`결제 환불 결과 불명: `·`결제 환불 결과 모순 격리: `(`ApplyRefundResultHandler`), `결제 카드 발급 결과 불명: `(`ApplyIssueResultHandler`·`ExpireBillingSetupsHandler`, 빌키 발급 응답을 잃어 등록을 닫음 — 선점한 요청이 죽어 리스가 지나면 `reason=lease_expired`), `결제 이중 승인 의심: `(`ApplyChargeResultHandler` `reason=APPROVAL_MISMATCH`·`ClassifyRemoteTransactionsHandler` `reason=KEY_MISMATCH`)와 키 `workspaceId=`·`attemptId=`·`orderId=`·`refundId=`·`setupId=`·`reason=` | 결제 알림이 읽을 문구입니다(APP-1575). Grafana 규칙은 배포 때 이 문구로 거릅니다(`docs/issues/PRO-75-billing/contract.md` 「배포 때 만들 Grafana 알림 규칙」). 금액·카드·이메일·빌링키·결제키는 싣지 않습니다. 문구·키·레벨을 바꾸면 알림을 먼저 확인합니다. `BillingMetricsIT` 가 이 줄의 문구와 대조합니다 |
| 결제 `WARN` `결제 승인 권한 반영 보류: `(`ApplyChargeResultHandler`, 키 `attemptId=`·`cycleId=`·`reason=`·`refundId=`) 가운데 `reason=approved_after_decline`(과 거절로 닫힌 시도의 `canceled_at_pg`) | 거절로 닫힌(FAILED) 시도에 PG 승인이 나타나 권한 없이 자동 환불을 건 줄이다(APP-1688). 망취소 의도가 남은 갱신 시도를 FAILED 로 닫으며 환불할 때도 이 줄이 `reason=net_cancel_requested`·`canceled_at_pg` 로 나오고(APP-1689) 알림 대상이 아니다. 조회가 틀렸거나 운영자 미승인 확정이 틀렸다는 신호라 알림 규칙 `heymoa 결제 WARN` 이 `결제 승인 권한 반영 보류: .*reason=approved_after_decline` 로 받는다(LogQL 은 `docs/issues/PRO-75-billing/contract.md` 「배포 때 만들 Grafana 알림 규칙」). 환불 의도를 처음 만들 때 시도마다 한 번이다. 다른 `reason=`(`charges_halted`·`cycle_closed` 등)은 알림 대상이 아니다. 금액·카드·결제키는 싣지 않는다. 문구·키를 바꾸면 알림을 먼저 확인합니다 |
| 결제 `INFO` 성공 문구 넷: `결제 승인 반영 완료: `(`ApplyChargeResultHandler`, 키 `workspaceId=`·`userId=`(결제자)·`attemptId=`·`cycleId=`·`kind=`(`PURCHASE`·`RENEWAL`)·`amountKrw=`·`periodEnd=`), `결제 환불 반영 완료: `(`ApplyRefundResultHandler`, 키 `workspaceId=`·`refundId=`·`attemptId=`·`orderId=`·`origin=`·`amountKrw=`·`rootEnded=`), `결제 구독 해지 예약 완료: `(`CancelBillingSubscriptionService`, 키 `workspaceId=`·`userId=`·`periodEnd=`), `결제 구독 기간 종료 완료: `(`RenewSubscriptionHandler`, 키 `workspaceId=`·`reason=` 값 `canceled`·`policy_changed`·`no_method`·`renewal_overdue`. `renewal_overdue` 는 갱신을 제때 열지 못해 청구 없이 끝낸 것이고 같은 때 `WARN` `결제 갱신 기한 초과 종료: `가 함께 남습니다) | 결제 운영 알림(Grafana → Slack)이 읽을 문구입니다(APP-1575). Grafana 규칙은 배포 때 만듭니다 — 규칙 이름 제안 `heymoa 결제 완료`·`heymoa 결제 환불`·`heymoa 구독 해지 예약`·`heymoa 구독 종료`, LogQL 은 `docs/issues/PRO-75-billing/contract.md` 「배포 때 만들 Grafana 알림 규칙」. 승인 줄은 결제 하나에 한 번입니다(어느 확정 경로든 처음 반영할 때만). 금액은 가격이라 싣고, 카드·이메일·이름·빌링키·결제키·영수증 주소는 싣지 않습니다. 문구·키를 바꾸면 알림을 먼저 확인합니다. `BillingMetricsIT` 가 이 줄과 대조합니다 |
| 결제 `INFO` 갱신 재청구 문구: `결제 갱신 재청구 예약 완료: `(`ApplyChargeResultHandler`, 키 `workspaceId=`·`cycleId=`·`attemptId=`(새 시도)·`closedAttemptId=`(망취소로 닫은 시도)·`reason=` 값 `NET_CANCEL_NOT_FOUND`·`NET_CANCELED`) | 결과 불명 갱신을 망취소로 닫고 같은 회차에 새 주문번호 시도를 만들 때 한 번입니다(APP-1689, APP-1687 의 `결제 갱신 같은 주문 재전송 완료: ` 와 지표 `billing.charge.resend.results` 를 대신합니다). 결제 운영 알림·대시보드가 재청구를 셀 문구입니다. 같은 자리의 `결제 갱신 새 카드 청구 예약 완료: `(미납 중 새 카드)는 그대로입니다. 금액·카드·빌링키·결제키는 싣지 않습니다. 문구·키를 바꾸면 알림을 먼저 확인합니다 |
| 결제 `INFO` 미납 문구 둘: `결제 거절 회차 반영 완료: `(`ApplyChargeResultHandler`, 키 `workspaceId=`·`subscriptionId=`·`cycleId=`·`kind=`·`attemptId=`·`pastDueEndsAt=`. 갱신이면 미납 유예 시작이고 `pastDueEndsAt` 이 유예 끝), `결제 구독 미납 종료 완료: `(`RenewSubscriptionHandler`, 키 `workspaceId=`·`subscriptionId=`·`reason=` 값 `unpaid`·`canceled`) | 미납 유예(APP-1623)의 시작과 끝입니다. 결제 운영 알림(Grafana → Slack)이 읽을 문구이고 규칙은 위 결제 `INFO` 줄과 함께 만듭니다(제안 이름 `heymoa 결제 거절`·`heymoa 구독 미납 종료`). 금액·카드·이메일·빌링키는 싣지 않습니다. 문구·키를 바꾸면 알림을 먼저 확인합니다 |

## IP·User-Agent

MDC는 OTel 로그 내보내기를 거쳐 Loki structured metadata로 그대로 나갑니다. 그래서 MDC에 넣는 것이 곧 운영 로그에 남기는 것입니다.

- **클라이언트 IP는 로그에 남기지 않습니다.** MDC에도, 메시지에도 넣지 않습니다. 로그와 PostHog를 잇는 키는 `userId`입니다(PostHog `distinct_id`, web identify, MDC `userId`).
- **IP가 필요한 곳은 요청에서 직접 읽습니다.** 로그인 세션 DB 저장과 레이트 리밋은 `clientIpOf(request)`를 씁니다. MDC를 거치지 않습니다.
- **User-Agent는 MDC에 둡니다**(`userAgent`, 200자로 자름). 데스크톱 앱 버전·브라우저별 문제 추적에 씁니다. 로그 패턴에는 넣지 않습니다.
