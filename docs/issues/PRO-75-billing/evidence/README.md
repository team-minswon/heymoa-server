# 결제 실행 증거 정리 (APP-1563)

이 문서의 숫자를 글에 쓸 때의 규칙:

1. 여기 적힌 숫자 가운데 **직접 실행해 결과 xml 에서 센 것만** 씁니다. 「진행판에 있다」「커밋 본문에 있다」는 근거가 아닙니다.
2. 숫자에는 **그 숫자를 낸 SHA** 를 함께 적습니다(같은 시험도 SHA 마다 개수가 다릅니다).
3. 실행하지 않은 것·재현하지 못한 것은 「미실행」「재현 못 함」으로 적고, 비슷한 숫자로 채우지 않습니다.

정리 시각 2026-11-12 08:15 KST. 실행 환경: macOS, OpenJDK 25.0.3, Docker 29.6.2(Testcontainers PostgreSQL·Valkey).
실행은 모두 detached 실행용 워크트리에서 했고, 결제 브랜치(`pro-75/billing`)에는 이 문서만 더했습니다. 결과 xml 원본은 저장소에 넣지 않았습니다 — 아래 명령으로 다시 뽑습니다.

## 1. 한 SHA 의 전체 회귀

| SHA | 명령 | 묶음(xml 파일) | 시험 | 실패 | 오류 | 누가 |
|---|---|---|---|---|---|---|
| `1b4b75ca` | `./gradlew spotlessCheck build` | 680 | 4,681 | 0 | 0 | 감독 실행(2026-11-12 07:48), 인용 |
| `c6303cf3` | `./gradlew build --continue` (7분 47초, BUILD SUCCESSFUL) | 680 | 4,681 | 0 | 0 | 이번 실행(07:54~08:02 KST) |

`c6303cf3` 은 `1b4b75ca` 위에 하네스 증거만 더한 커밋이라 같은 수가 나온 것이 맞습니다.

### 결제 시험만 센 수 (`c6303cf3`)

**기준**: 결과 xml 의 `classname` 이 `com.heymoa.billing.` 으로 시작하거나, 클래스 이름에 `Billing` 또는 `RecordingUsage` 가 들어간 것.
여기에 걸리는 다른 패키지 클래스는 넷입니다 — `BillingPurchaseAcceptanceTest`(인수), `RecordingUsageCloseHandlerIT`·`RecordingUsageCloseHandlerTest`(전사 패키지의 사용량 정산),
`BillingPropertiesTest`(`shared.infra`). **기준 밖으로 빠진 것**: 결제 알림을 함께 보는 `NotificationControllerApiTest`·`NotificationSettingsTest`, 결제 enum 을 함께 못박는
`ExposedEnumContractTest`, 결제 단계(`BillingSteps`)를 쓰는 `TranscriptionAcceptanceTest` 처럼 결제를 일부 검증하는 공용 시험은 세지 않았습니다.

| 분류 | 모듈 | 도구 | 시험 |
|---|---|---|---|
| 단위 (`*Test`, Spring 없음) | `core` | Kotest·MockK | 39 (결제 패키지 35 · 그 밖 4) |
| 통합 (`*IT`, 서버 전체 컨텍스트 + PostgreSQL) | 루트 | JUnit·Testcontainers | 197 (application 161 · persistence 24 · 전사 패키지 사용량 정산 12) |
| PG 어댑터 HTTP 통합 (`*IT`, MockWebServer) | `api` | JUnit | 62 (토스 30 · fake PG 25 · fake 거래 목록 5 · 경계 로그 2) |
| API (`*ApiTest`) | 루트 | REST Assured | 17 |
| 인수 (`*AcceptanceTest`) | 루트 | JUnit | 2 |
| 문서 (`*DocsTest`, `@WebMvcTest` 슬라이스) | `api` | REST Docs | 40 |
| **합** | | | **357** (클래스 54, 실패 0) |

클래스별 수(`c6303cf3`): AcknowledgeBillingReviewServiceIT 2 · ApplyChargeResultHandlerIT 2 · ApplyIssueResultHandlerIT 8 · ApplyRemoteTransactionsHandlerIT 11 ·
BillingControllerApiTest 3 · BillingControllerDocsTest 18 · BillingKeyDeletionHandlerIT 5 · BillingMetricsIT 6 · BillingOperatorControllerApiTest 3 · BillingPeriodTest 5 ·
BillingPgHttpLogIT 2 · BillingPlansTest 2 · BillingPropertiesTest 2 · BillingPurchaseAcceptanceTest 2 · BillingReturnControllerApiTest 8 · BillingReturnControllerDocsTest 3 ·
BillingSubscriptionControllerApiTest 3 · BillingSubscriptionControllerDocsTest 17 · BillingTransitionTest 15 · CancelBillingSubscriptionServiceIT 7 · CancelRefundHandlerIT 8 ·
ClassifyRemoteTransactionsHandlerIT 4 · CollectTransactionsServiceIT 6 · CompleteBillingSetupServiceIT 2 · CreateBillingSetupServiceIT 9 · CycleRepositoryIT 7 ·
EntitlementGrantRepositoryIT 3 · ExpireBillingSetupsHandlerIT 2 · FakePgBillingProviderIT 25 · FakePgTransactionListerIT 5 · GetWorkspaceBillingServiceIT 4 ·
HaltBillingOnResponsibleLeftIT 9 · HaltBillingOnResponsibleLeftTest 2 · MutationRetryPolicyTest 4 · PaymentAttemptRepositoryIT 5 · ReceiveBillingCallbackServiceIT 5 ·
RecordingUsageCloseHandlerIT 12 · RecordingUsageCloseHandlerTest 2 · RecordingUsageControllerDocsTest 2 · RecordingUsageHandlerIT 16 · RecordingUsageHandlerTest 1 ·
RecoverBillingTickServiceIT 9 · RefundRepositoryIT 3 · RequestOperatorRefundServiceIT 9 · ResolveChargeAttemptServiceIT 7 · ResolveRefundServiceIT 2 ·
RunBillingRenewalTickServiceIT 16 · RunBillingTickServiceIT 4 · RunBillingTickServiceTest 3 · SetupRepositoryIT 2 · SubscriptionRepositoryIT 4 · TossBillingProviderIT 30 ·
WatchBillingHandlerTest 3 · WatchBillingIT 8.

> `TossBillingProviderIT`(토스 어댑터 시험)는 당시 기준이며, 그 뒤 PG 가 나이스페이 어댑터로 바뀌어 지금은 그 시험 파일이 없습니다(APP-1600).

## 2. 수정 전 실패 수 (원자료)

**방법**: 실행용 워크트리에서 「고친 커밋의 바로 앞 커밋」을 checkout 하고, 고친 커밋에서 추가·수정된 시험 파일만 `git checkout <고친 커밋> -- <파일>` 로 얹어
그 시험 클래스만 돌렸습니다. 제품 코드는 앞 커밋 그대로입니다. 「처음부터 통과」(앞 커밋에서도 통과)한 새 시험은 **방어 설계·검증** 으로 분류합니다.

| 항목 | 고친 커밋 | 앞 커밋 | 돌린 시험 | 시험 | 실패 | 판정 |
|---|---|---|---|---|---|---|
| (가) codex 1회차 수정 묶음 | `a9c70a24`+`80783fc3` | `291d728a` | 결제 패키지 루트 시험 전부, 15개 파일 중 컴파일되는 12개를 얹음 | 56 (새 시험 14) | **13** (모두 새 시험) | 새 시험 17 중 14 실행·13 실패·1 통과, 3 은 컴파일 불가 |
| (나) 녹음 뒤 종료 전 삭제로 Free 한도 우회 | `951bb6d5` (원 커밋 `a132d3bc`) | `645ec527` (원 `33abf32d`) | `RecordingUsageNoteDeletionCleanupIT`, 단언 1줄 뺌 | 10 | **7** (두 앞 커밋 모두 7) | 나머지 4 파일은 컴파일 불가 |
| (다-1) 운영자 입구 404 | `31a01519` | `582954fd` | `BillingOperatorControllerApiTest` | 2 | 1 | 버그 개선 |
| (다-2) 지난 기간 환불이 갱신을 멈춤 | `13f31fea` | `31a01519` | `RequestOperatorRefundServiceIT` | 9 | 1 | 버그 개선 |
| (다-3) 갱신 금액을 설정에서 읽음 | `ea5a31d9` | `8837d80d` | `RunBillingRenewalTickServiceIT` | 15 | 1 (새 시험 2 중) | 금액 1건 버그 개선, 상품 버전 1건은 처음부터 통과(방어) |
| (다-4) 수동 확인 중 해지 | `eb72fd63` | `e15fa321` | `CancelBillingSubscriptionServiceIT` | 7 | 1 | 버그 개선 |
| (다-5) 결과 대기 지급이 끝 시각 뒤 Free | `2a6985a1` | `56ac203c` | `RunBillingRenewalTickServiceIT` | 12 | 1 (기존 시험에 단언 추가) | 버그 개선 |
| (다-6) PG 어댑터 없으면 Free 녹음 403 | `07766d15` | `53b1134e` | `RecordingUsageHandlerIT` | 14 | 1 | 버그 개선 |
| (라) 첫 녹음 동시 시작 잠금 | `7c26579b`(시험만) | — | `RecordingUsageHandlerIT` | 아래 표 | | 아래 |

같은 시험을 고친 커밋 자체에서 돌린 대조: `80783fc3` 결제 루트 시험 59·실패 0, `951bb6d5` 의 해당 네 클래스 30·실패 0, 단언 1줄 뺀 `RecordingUsageNoteDeletionCleanupIT` 를 `951bb6d5` 에서 10·실패 0.

### (가) `a9c70a24`·`80783fc3` ← 앞 커밋 `291d728a`

- 얹으려던 파일 15개: `CycleRepositoryIT`·`SubscriptionRepositoryIT`(a9c70a24), `ApplyChargeResultHandlerIT`·`ApplyIssueResultHandlerIT`·`CompleteBillingSetupServiceIT`(새 파일),
  `CreateBillingSetupServiceIT`·`ExpireBillingSetupsServiceIT`·`GetWorkspaceBillingServiceIT`·`HaltBillingOnResponsibleLeftIT`·`ReceiveBillingCallbackServiceIT`·`RecoverBillingTickServiceIT`·
  `RunBillingTickServiceIT`·`PaymentAttemptRepositoryIT`·`SetupRepositoryIT`, 지원 코드 `support/billing/ScriptedBillingProvider.kt`.
- **15개 그대로는 재현 못 함**: `RecoverBillingTickServiceIT`(tick 이 `Instant` 대신 시계를 받음), `PaymentAttemptRepositoryIT`·`SetupRepositoryIT`(`claimDue`·`claimRecoverable` 인자 추가)가
  앞 커밋 제품 코드와 컴파일되지 않습니다(`:compileTestKotlin` 오류 10줄). 그래서 이 셋은 앞 커밋 판으로 두고 나머지 12개만 얹었습니다.
- 결과(56 시험, 실패 13): 새 시험(이름이 `291d728a` 에 없던 것) 14 가운데 13 실패, 1 통과(`SubscriptionRepositoryIT [4] billing_anchor_day = 3` — 이 CHECK 는 수정 전에도 있었다). 기존 이름 시험 실패 0.
- 실패한 시험(13 중 10):
  `ApplyChargeResultHandlerIT` root 잠금을 기다리기 전에 시도를 읽은 결과 불명 반영은 먼저 커밋된 승인과 지급을 덮지 않는다 ·
  `ApplyIssueResultHandlerIT` root 잠금을 기다리기 전에 등록을 읽은 발급 불명 반영은 먼저 커밋된 발급을 ISSUE_UNKNOWN 으로 되돌리지 않는다 ·
  `CompleteBillingSetupServiceIT` 확정 실패만 남은 OPEN cycle 의 상품 조건이 새 등록과 다르면… · 조건이 다른 OPEN cycle 에 확정 실패가 아닌 시도가 있으면… ·
  `RunBillingTickServiceIT` 집행 대상에서 빠진 공간은 아직 보내지 않은 발급·승인을 보내지 않고… · 상위 트랜잭션 안에서 tick 을 부르면… ·
  `CycleRepositoryIT` period_start · period_end · scheduled_period_start · scheduled_period_end (나머지 3: `SubscriptionRepositoryIT` current_period_start · current_period_end · billing_anchor_local_time)
- **잠금 전 읽기(리뷰 1회차 1번)의 실제 실패 내용**: 발급은 `expected: ISSUED but was: ISSUE_UNKNOWN` — 먼저 커밋된 발급 완료가 결과 불명으로 되돌아갔습니다.
  승인은 상태(SUCCEEDED)·paymentKey 단언은 통과하고 `requiresManualReview` 가 `true` 로 남아 실패했습니다(`ApplyChargeResultHandlerIT.kt:74`) — **승인이 「모름」으로 돌아간 것이 아니라 수동 확인 오탐**입니다.
- 실행하지 못한 새 시험 3(모두 `RecoverBillingTickServiceIT`): 집행 대상에서 빠진 공간이라도 이미 보낸 승인은 조회로 확정하고 다시 보내지는 않는다 ·
  집행 대상에서 빠진 공간의 조회 NotFound 는 기한 안이어도 다시 보내지 않고 UNKNOWN 으로 둔다 · 조회하는 사이 재전송 기한이 지나면 tick 시작 시각이 기한 안이었어도 승인을 다시 보내지 않는다.
- **「통합 테스트 29개」 확인**: `291d728a` 에서 결제 루트 시험 42(실패 0), 그 바로 앞 세 커밋 전인 `86971a76` 에서 13(저장소 IT 만). 차 29 가
  `e98b9afd`·`07932156`·`291d728a` 가 더한 application 통합 시험입니다(CreateBillingSetupServiceIT 6 · ExpireBillingSetupsServiceIT 1 · GetWorkspaceBillingServiceIT 4 ·
  HaltBillingOnResponsibleLeftIT 6 · ReceiveBillingCallbackServiceIT 5 · RecoverBillingTickServiceIT 5 · RunBillingTickServiceIT 2). 29 개 모두 `291d728a` 에서 통과합니다.

### (나) `951bb6d5`(원 `a132d3bc`) ← `645ec527`(원 `33abf32d`)

- 고친 커밋의 시험 파일 5개(`TranscriptionSessionControllerDocsTest`·`RecordingUsageHandlerTest`·`RecordingUsageNoteDeletionCleanupTest`·`RecordingUsageHandlerIT`·`RecordingUsageNoteDeletionCleanupIT`)를
  그대로 얹으면 **재현 못 함**: `core` 시험은 새 클래스 `RecordingUsageNoteDeletionCleanup`·새 메서드 `enforcesProject` 를, `RecordingUsageHandlerIT` 는 새 인자 `closed` 를 불러 컴파일되지 않습니다.
- 가장 가까운 방법: 새 시험 10개가 모인 `RecordingUsageNoteDeletionCleanupIT` 하나만 얹고, 수정 뒤에만 있는 `usage.enforcesProject(...)` 단언 **한 줄을 빼서** 돌렸습니다(10번째 시험의 나머지 단언 3개는 그대로).
- 결과: `645ec527`·`33abf32d` 모두 10 중 **7 실패**. 실패: 녹음하고 지우기를 반복하면 Free 한도가 소진돼 다음 시작이 거절된다 · 녹음 중인 노트를 지우면 저장된 오디오 길이만큼 사용량을 남기고 예약을 푼다 ·
  오디오 없이 READY 인 세션의 노트를 지우면 예약만 푼다 · 종료했지만 봉인 전인 노트를 지우면… · 워크스페이스 삭제의 노트 걸음도 봉인 전 세션을 정산한다 ·
  삭제가 쥔 노트 잠금 뒤에 줄 선 봉인은… · 삭제가 커밋된 뒤 도착한 봉인과 재봉인은…. 통과(방어): 봉인된 노트를 지워도 사용량은 그대로다 · 봉인이 쥔 노트 잠금 뒤에 줄 선 삭제는 봉인된 값을 다시 세지 않는다 ·
  집행 대상이 아닌 공간의 노트를 지우면 사용량 표를 건드리지 않는다(뺀 한 줄 제외).
- 「8건」과의 차이 1건은 확인하지 못했습니다. 10번째 시험이 원래 부르던 `enforcesProject` 는 수정 전에 없던 메서드라 그 시험은 원래 형태로는 「실패」가 아니라 「컴파일 불가」입니다.

### (다) 리뷰 5회차 뒤 수정 — 실패 내용

| 커밋 | 실패한 시험 | 실패 메시지 요약 |
|---|---|---|
| `31a01519` | 운영자가 아니면 본문이 잘못됐거나 없거나 깨져도 검증보다 먼저 404 다 | `Expected status code <404> but was <400>` |
| `13f31fea` | 갱신이 성공한 뒤 지난 기간 결제를 환불하면 그 결제의 지급만 거두고 다음 갱신은 멈추지 않는다 | `Expecting value to be false but was true` |
| `ea5a31d9` | 갱신은 금액 설정이 아니라 직전에 결제한 회차의 금액으로 청구한다 | `expected: 5000L but was: 9900L` (설정 금액이 청구됨). 같은 커밋의 「동의한 상품 버전이 다르면 갱신을 열지 않는다」는 수정 전에도 통과 |
| `eb72fd63` | 수동 확인 중에도 해지 예약은 받고 재개는 거절한다 | 허용 동작이 `[REFRESH_STATUS]` 뿐, `CANCEL_SUBSCRIPTION` 없음 |
| `2a6985a1` | 결과 불명 갱신은 유예가 지나도 닫지 않고 복구 조회로 승인되면 예정 기간으로 이어진다(이 커밋이 단언 추가) | 유효 지급이 `[]`, `GRACE` 없음 |
| `07766d15` | PG 어댑터가 없어도 집행 공간의 첫 녹음은 시작하고 계약 없이 Free 사용량을 센다 | `BillingNotAvailableException` |

### (라) `7c26579b` — 잠금을 빼면 실패하는가

잠금 제거는 실행용 워크트리에서만: `RecordingUsageHandler.openRoot` 가 `workspaceMemberChangeHandler.lock(workspaceId)`(workspace `FOR NO KEY UPDATE`) 대신
`workspaceRepository.findById(workspaceId)`(잠그지 않음)를 쓰게 바꿨습니다. 끝난 뒤 되돌렸습니다.

| 제품 코드 | 시험 판 | 실행 | 시험·실패 | 실패한 시험과 이유 |
|---|---|---|---|---|
| `7c26579b` 그대로 | 새 판 | 1 | 16·0 | — |
| 잠금 뺌 | 새 판(`7c26579b`) | 1 | 16·2 | 「집행 목록이 전체면 … 동시에 둘이 시작해도 …」, 「구매 시작과 첫 녹음 시작이 겹쳐도 …」 — 둘 다 `PID 79 의 잠금 뒤에 줄 선 커넥션이 2개 나타나지 않았습니다`(전제 확인에서 실패) |
| 잠금 뺌 | 옛 판(`13f31fea`) | 5 | 매번 15·1 | 「집행 목록이 전체면 … 동시에 둘이 시작해도 …」 — `duplicate key value violates unique constraint "uq_billing_subscriptions_workspace"` |

해석: 이 자리에서는 **옛 시험도 잠금 제거를 5번 모두 잡았습니다** — 두 스레드가 동시에 root 를 INSERT 하면 workspace 유일 제약이 터지기 때문입니다.
새 시험이 더한 것은 (1) 「둘이 실제로 겹쳤다」를 DB 로 확인해 전제가 무너지면 결정적으로 실패하는 것, (2) 구매 시작과의 겹침이라는 새 경우입니다.
그래서 `7c26579b` 은 「통과했지만 경합을 만들지 않던 시험」의 사례가 **아닙니다.** 블로그 ② 의 그 사례(옛 `commitBehind` 가 잠금을 빼도 통과)는 `26882d10` 본문의 기록이고,
이번에 다시 돌리지 않았습니다. 같은 커밋 본문의 「쓰는 IT 22개」는 `git grep -l commitBehind 26882d10 -- src/test` 로 22 파일임을 확인했습니다(정적 확인).

## 3. 완료 수준

수단: **시험** = 단위·통합 시험(`c6303cf3` 에서 357 통과), **하네스** = 실제 프로세스(앱 jar + 독립 fake PG + 컨테이너, 마지막 실행 `1b4b75ca` 감독), **브라우저(목)** = web 화면을 목 서버로, **리뷰** = codex 정적 리뷰 5회.

| 영역 | 무엇을 어떤 수단으로 확인했나 | 실행하지 않은 것 |
|---|---|---|
| 첫 구매·결과 불명 복구 | 시험: 등록 생성·complete·callback·실행 tick·복구 tick·결과 반영(Create·Complete·ReceiveCallback·RunBillingTick·RecoverBillingTick·ApplyCharge·ApplyIssue IT, 인수 2). 하네스: A1 응답 유실·A2 앱 강제 종료·A3 결과 TX 직전 종료·A4 재전송 기한 밖·B1 같은 명령 10 동시 | 실제 PG |
| 갱신·해지·거절 종료 | 시험: `RunBillingRenewalTickServiceIT` 16·`CancelBillingSubscriptionServiceIT` 7·구독 API 3·문서 17·이탈 중단 11·빌링키 삭제 5. 하네스: G1 갱신 응답 유실·G2 갱신 확정 거절 | 실제 PG, 장기간(달 경계·말일 anchor) 실시간 진행 — 하네스는 DB 의 기간을 한 달 당겨 흉내 |
| 환불(운영자·보상·대사) | 시험: `RequestOperatorRefundServiceIT` 9·`CancelRefundHandlerIT` 8·`ResolveRefundServiceIT` 2·`RefundRepositoryIT` 3·운영자 API 3. 하네스: A5 보상 환불, R2 외부 전액 취소 | 실제 PG 취소, 부분 취소 |
| 거래 대사 | 시험: 수집 6·분류 4·적용 11·fake 거래 목록 5. 하네스: R1(복구 한도 뒤 대사가 확정)·R2(외부 취소) — 앱이 스스로 수집 | 실제 PG 거래 목록, 하루 한 번 운영 간격 |
| 녹음 사용량 | 시험: `RecordingUsageHandlerIT` 16·`RecordingUsageCloseHandlerIT` 12·단위 3·문서 2 | 하네스 없음(실제 녹음 소켓·S3 로는 안 봄) |
| 종료 알림 | 시험: `RunBillingRenewalTickServiceIT`(d8e88f88 이 85줄 더함)·`NotificationControllerApiTest`(기준 밖). 하네스: G2 에서 ADMIN 2명에 1건씩 | 브라우저에서 알림 누름 → 요금제 탭 이동은 web 쪽 기록만 |
| 운영 명령 | 시험: `ResolveChargeAttemptServiceIT` 7·`ResolveRefundServiceIT` 2·`AcknowledgeBillingReviewServiceIT` 2·운영자 API 3 | 하네스·실제 운영자 계정으로는 안 봄 |
| 지표 | 시험: `BillingMetricsIT` 6·`WatchBillingIT` 8·`WatchBillingHandlerTest` 3 | 실제 프로세스의 `/actuator/prometheus` 노출·Grafana 규칙(규칙은 아직 없음) |
| 실제 PG | 시험: `TossBillingProviderIT` 30 — MockWebServer 응답 대조(공식 문서 기준)뿐 | **미실행** — 토스 테스트 상점 키 없음 |
| web 화면 | 이번에 실행 안 함. 진행판 기록: 목 서버 브라우저 확인(1440·1024), 실제 서버 + fake PG 로 첫 구매(APP-1564·1566 검증), 구매·해지·재개·카드 변경·환불(APP-1565 기록) | 실제 서버 e2e 자동 시험 **미실행**. 진행판의 실제 서버 확인은 이 문서가 원자료(로그·화면)를 보지 못했다 |

> `TossBillingProviderIT`(토스 어댑터 시험)는 당시 기준이며, 그 뒤 PG 가 나이스페이 어댑터로 바뀌어 지금은 그 시험 파일이 없습니다(APP-1600).

리뷰(정적): codex 1~5회 원문은 `결제-기능-추가/조사/리뷰/codex-review-{1..5}-out.md`(저장소 밖). 리뷰는 시험을 돌리지 않았습니다.

하네스 마지막 실행: 2026-11-13 `69d29df2`(시간 기준 수동 확인·감시 분리) 열셋 pass + R1 은 하네스를 고친 `14d3178b` 에서 pass — runId·숫자는 `../harness/README.md` 「시간 기준 수동 확인·감시 분리 뒤 열네 시나리오」. 그 앞은 `c35ce5cd` 「조회 세 날짜·승인 전송 보류 뒤 열네 시나리오」.

## 4. 스케줄러 배선 증거

| 주장 | 기대는 증거 |
|---|---|
| tick 하나가 무엇을 하는가(실행·복구·갱신·수집·감시의 결과) | **시험** — `RunBillingTickService`·`RecoverBillingTickService`·`RunBillingRenewalTickService` 등을 시험이 시각을 넘겨 직접 부릅니다. `BillingMetricsIT` 는 `BillingTickScheduler` 의 메서드를 직접 부릅니다 |
| 시험 중에는 `@Scheduled` 가 돌지 않는다 | `SchedulingConfig.Enable` 이 `@Profile("!test")` + `@EnableScheduling`. 시험은 모두 `test` 프로필이라 시계가 스스로 돌지 않습니다(정적 확인) |
| 실제 프로세스에서 시계가 스스로 돈다 | **하네스** — `local` 프로필 jar 에 `billing.tick.*`·`billing.collection.*` 간격만 짧게 주고, 하네스는 tick 을 부르지 않습니다. A1~B1·G1·G2 의 복구·갱신과 R1·R2 의 거래 수집이 앱 스스로 일어난 결과입니다(`1b4b75ca` 열 시나리오 pass) |
| 운영 기본 간격(실행 5s·복구 30s·갱신 1m·수집 하루, 첫 회 5분 뒤) | 코드의 기본값(`@Scheduled` 의 `${…:기본}`)과 `application.yml` 만 읽음. **그 간격으로 돌려 본 적 없음** |
| 운영 프로필에서 스케줄러가 켜진다 | **확인 안 함.** `@Profile("!test")` 라 `prod` 에서도 켜질 것으로 읽히지만 prod 프로필로 띄워 본 적은 없습니다. 집행 목록(`billing.enforced-workspace-ids`) 기본이 빈 값이라 켜져도 SQL 없이 0건으로 끝나는 것은 `b280c60c` 의 시험이 봅니다 |

## 5. `firstRunPassed`

manifest 76개 가운데 값이 있는 것은 9개(`"yes"` 7·`"no"` 2)이고 67개는 `null` 입니다. `--first-run` 을 사람이 줄 때만 채워지므로 2026-11-11 09시대 첫 실행과
R1·R2 첫 실행에만 있습니다. manifest 는 고치지 않았습니다. 아래는 증거 디렉터리 시각·`codeSha`·README 실행 표로 복원한 것입니다.

| 시나리오 | 첫 실행 (runId · codeSha) | 첫 판정 | manifest 값 | 처음부터 pass 였나 |
|---|---|---|---|---|
| A1 | `A1-20261111T092559Z-c1a49a` · `b280c60c` | fail | no | **아니오** — 조회로 SUCCEEDED 된 시도에 `PG_RESULT_UNKNOWN` 이 남음 → `4115cfdd` 뒤 `092828Z` pass |
| A2 | `A2-20261111T093259Z-d2b3ca` · `4115cfdd` | pass | yes | 예 |
| A3 | `A3-20261111T093330Z-b81a08` · `4115cfdd` | pass(지금 규칙이면 inconclusive) | yes | 결과 검사는 처음부터 맞음. **노린 지점 도달은 아님** — 시간으로 죽이던 방식 12회 중 2회 도달(`135654Z`·`151710Z`), 잠금으로 붙드는 방식(`58c4f651`~) 7회 중 7회 도달 |
| A4 | `A4-20261111T093000Z-231602` · `4115cfdd` | pass | yes | 예 |
| A5 | `A5-20261111T093055Z-e1f634` · `4115cfdd` | pass | yes | 예 |
| B1 | `B1-20261111T093112Z-0a9e30` · `4115cfdd` | pass | yes | 예 |
| R1 | `R1-20261111T121019Z-5cbf4c` · `fe67b01f` | pass | yes | 예 (이 실행은 하네스 README 표에 없음, `d79858db` 이 증거를 더함) |
| R2 | `R2-20261111T121048Z-d4f40c` · `fe67b01f` | pass | yes | 예 (같음) |
| G1 | `G1-20261111T222612Z-7f3119` · `58c4f651` | pass | null | 증거상 첫 실행 pass. 커밋하지 않은 앞선 실행이 있었는지는 **확인 못 함** |
| G2 | `G2-20261111T222643Z-b1cd78` · `58c4f651` | pass | null | 같음 |

## 6. 다시 실행하는 명령

저장소 루트에서. Docker·Java 25 필요.

```bash
# 전체 회귀
./gradlew spotlessCheck build

# 결제 시험만(위 1절 기준). c6303cf3 에서 이 명령을 돌려 54 묶음·357 시험·실패 0(1분 12초)을 확인
./gradlew :core:test --tests 'com.heymoa.billing.*' --tests '*RecordingUsage*' --tests '*BillingPropertiesTest' \
  :api:test --tests 'com.heymoa.billing.*' \
  :test --tests 'com.heymoa.billing.*' --tests '*RecordingUsage*' --tests '*BillingPurchaseAcceptanceTest'

# 하네스 전 시나리오 / 하나(이미 만든 jar 로)
python3 -I docs/issues/PRO-75-billing/harness/harness.py all
python3 -I docs/issues/PRO-75-billing/harness/harness.py A3 --skip-build
```

수정 전 재현은 **작업 트리를 더럽히므로 버려도 되는 detached 워크트리에서** 합니다. 끝나면 `git reset --hard && git checkout --detach <원래 SHA> && git clean -fd`.

```bash
T=src/test/kotlin/com/heymoa; A=$T/billing/application; I=$T/billing/infra/persistence

# (가) 컴파일되는 12개 파일만 얹음 → 56 시험·13 실패
git checkout --detach 291d728a
git checkout 80783fc3 -- $I/CycleRepositoryIT.kt $I/SubscriptionRepositoryIT.kt $A/ApplyChargeResultHandlerIT.kt \
  $A/ApplyIssueResultHandlerIT.kt $A/CompleteBillingSetupServiceIT.kt $A/CreateBillingSetupServiceIT.kt \
  $A/ExpireBillingSetupsServiceIT.kt $A/GetWorkspaceBillingServiceIT.kt $A/HaltBillingOnResponsibleLeftIT.kt \
  $A/ReceiveBillingCallbackServiceIT.kt $A/RunBillingTickServiceIT.kt $T/support/billing/ScriptedBillingProvider.kt
./gradlew :test --tests 'com.heymoa.billing.*'
# 「29개」: 291d728a 와 86971a76 에서 각각 위 마지막 줄만 돌려 42·13

# (나) 단언 한 줄을 빼고 → 10 시험·7 실패 (33abf32d + a132d3bc 도 같음)
F=$T/transcription/application/RecordingUsageNoteDeletionCleanupIT.kt
git checkout --detach 645ec527 && git checkout 951bb6d5 -- $F
perl -ni -e 'print unless /usage\.enforcesProject/' $F
./gradlew :test --tests 'com.heymoa.transcription.application.RecordingUsageNoteDeletionCleanupIT'

# (다) 각각: 앞 커밋 checkout → 고친 커밋의 시험 파일 하나 → 그 클래스만
git checkout --detach 582954fd && git checkout 31a01519 -- $T/billing/presentation/api/BillingOperatorControllerApiTest.kt
./gradlew :test --tests 'com.heymoa.billing.presentation.api.BillingOperatorControllerApiTest'
#   13f31fea ← 31a01519 : $A/RequestOperatorRefundServiceIT.kt
#   ea5a31d9 ← 8837d80d : $A/RunBillingRenewalTickServiceIT.kt
#   eb72fd63 ← e15fa321 : $A/CancelBillingSubscriptionServiceIT.kt
#   2a6985a1 ← 56ac203c : $A/RunBillingRenewalTickServiceIT.kt
#   07766d15 ← 53b1134e : $A/RecordingUsageHandlerIT.kt

# (라) 잠금을 뺀 7c26579b 에서 새 판(그대로)·옛 판(13f31fea 의 시험) 시험
git checkout --detach 7c26579b
perl -0pi -e 's/commandHandler\.lockOrOpenRoot\(workspaceMemberChangeHandler\.lock\(workspaceId\)\)/commandHandler.lockOrOpenRoot(requireNotNull(workspaceRepository.findById(workspaceId)))/; s/(    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,\n)/$1    private val workspaceRepository: com.heymoa.workspace.application.WorkspaceRepository,\n/' \
  core/src/main/kotlin/com/heymoa/billing/application/RecordingUsageHandler.kt
./gradlew :test --tests 'com.heymoa.billing.application.RecordingUsageHandlerIT'          # 새 판: 16·2
git checkout 13f31fea -- $A/RecordingUsageHandlerIT.kt
./gradlew :test --tests 'com.heymoa.billing.application.RecordingUsageHandlerIT'          # 옛 판: 15·1
```

결과는 각 모듈의 `build/test-results/test/*.xml` 에서 셉니다(`<testcase>` 의 `failure`·`error` 자식).
