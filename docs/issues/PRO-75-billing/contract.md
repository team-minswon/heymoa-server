# PRO-75 결제 구현 계약

2026-11-11, 기준 `origin/dev` c19ef268. 설계 원문은 저장소 밖 `/Users/kms/Desktop/heymoa/결제-기능-추가/` 의 11(DB)·12(화면/API)·17(PG)·18·19(순서) 입니다. 이 문서는 그 설계를 현재 코드에 맞춰 좁힌 구현 결정이고, 원문과 다르면 이 문서가 우선합니다. 가격·제공량은 시험 fixture 입니다.

## 현재 dev 와 설계의 차이

| 설계의 가정 | 실제 dev | 결정 |
| --- | --- | --- |
| `boot` 조립 모듈 | 루트 프로젝트가 조립, 모듈은 core·persistence·infra·api·realtime | billing 은 `com.heymoa.billing` 패키지로 core/persistence/api 에 걸침 |
| workspace 경로가 billing 가드를 직접 호출 | 층 순서상 workspace 는 billing 을 import 할 수 없음 | `LAYER_ORDER` 의 `feedback` 다음에 `billing`. 이탈은 workspace 가 내는 동기 이벤트를 billing 이 같은 TX 에서 구독 |
| 강등 이벤트 | `WorkspaceMembershipEndedEvent` 만 있음(LEAVE/REMOVE/WORKSPACE_DELETED/WITHDRAW) | 역할 변경용 `WorkspaceMemberRoleChangedEvent` 를 workspace 에 추가 |
| billing 표가 workspace 를 참조 | `WorkspaceDeletionStore.purge()` 가 원시 SQL 로 표를 지움 | billing 표는 workspace·user FK 없음(논리 참조). purge 를 고치지 않음 |
| 논리 청크 단위 사용량 예약·확정 | 겹침이 제거된 길이는 `transcription_sessions.audio_samples` 하나, 봉인 때만 기록. 세션에 workspace_id 없음. 노트 삭제는 CASCADE | 사용량 원장은 세션 ID 를 키로 하는 FK 없는 표. 봉인 4경로에서 절댓값→차분 반영. 7단계에서 확정 |
| 워크스페이스 동시 녹음 1개 | 노트당 열린 세션 1개만 강제 | 동시 녹음은 허용하고 시작 때 봉인된 사용만 본다(잔여가 남은 동안의 시작은 진행 중 녹음이 있어도 모두 통과, O4) |
| PG 호출을 outbox dispatcher 로 | `PublishOutboxHandler.publishNext()` 는 TX 안에서 dispatch | PG 호출은 billing 전용 claim 패턴. outbox 는 결과 확정 뒤 후속에만 사용 |
| setup 의 발급 결과 | — | 발급됨 `ISSUED`, 카드사 확정 거절 `ISSUE_REJECTED`, 응답을 잃음 `ISSUE_UNKNOWN`(닫힌 상태 — 다시 보내지 않는다). 셋 다 진행 중 슬롯 밖 (APP-1600) |
| `BillingProvider`·`BillingMode` 는 billing 소유 | `shared/infra/BillingProperties` 가 기본값 타입으로 쓰면 shared → billing 후방 import | 두 enum 은 `shared/domain`, `ProviderScope` 는 contract·attempt 가 쓰므로 `billing/domain` |
| attempt 의 test_code·outbound_request_fingerprint·scenario_id | 토스 Test-Code·변조 시험 전이라 쓰는 코드가 없음 | 넣지 않음. 요청 지문·시나리오 열은 변조 시험을 만들 때 ALTER 로 추가(Test-Code 를 쓰던 토스 어댑터는 2026-11-12 지웠다) |
| subscription `version` 은 낙관적 수정 버전 | 엔티티를 모델과 갈라 `@Version` 으로는 모델 스냅샷 비교가 안 됨 | `@Version` 아님. 도메인 메서드가 올리고 명령이 `expectedVersion` 과 비교 |
| 강등 이벤트를 `shared/application/event` 에 | 이벤트가 `WorkspaceMemberRole`(workspace 도메인)을 싣는다. 같은 성격의 `WorkspaceMembershipEndedEvent` 도 workspace 에 있음 | `WorkspaceMemberRoleChangedEvent` 는 `workspace/application/event`. billing 이 workspace 를 import 하는 것은 층 순서상 허용 (APP-1556) |
| 발급 거절·취소의 정제된 코드를 setup 에 저장 | setup 표에 코드 열이 없음 | `V20261112_2219` 으로 `billing_setups.failure_code` 추가 (APP-1556) |
| 같은 requestKey 재전송은 같은 setup | — | 재전송·본인 진행 중 등록은 그 setup 을 200 으로 돌려준다. 이어 가려면 그 등록에 카드를 제출한다 (APP-1556·APP-1600) |
| 재결제는 유효한 담당자 동의로 | 다른 ADMIN 이 남의 카드로 청구할 수 있음 | (2026-11-11 지움) 확정 거절 뒤 재결제 명령이 없다 — 거절은 그 회차를 닫고 카드를 지우며 다시 쓰려면 카드 등록부터 새로 한다(아래 「확정 거절」) |
| 조회 반복 한도·backoff | attempt 에 조회 횟수 열이 없음 | claim_generation 을 회수로 본다. `billing.recovery-claim-limit`(20) 이상이면 수동 확인, 다음 조회는 `unknown-recheck × min(회수, 10)` (APP-1556). **승인은 2026-11-13(APP-1600)부터 시간 기준이다** — 「PG 포트」의 「결과 불명 승인의 조회 일정과 수동 확인」. 환불·빌링키 삭제는 그대로 |
| 늦은 승인은 보상 환불(19) | — | 승인 사실(SUCCEEDED·paymentKey)과 cycle PAID 는 남기고 root ACTIVE·지급은 하지 않는다. **같은 결과 TX 에서** COMPENSATION 환불 의도(PENDING)를 남기고 attempt 에는 `errorCode=COMPENSATION_REQUIRED` 만(수동 확인 아님). 금액이 다르면 `AMOUNT_MISMATCH` 수동 확인, 환불하지 않음 (APP-1556 → APP-1557) |
| 중단 뒤 미전송 청구(19 「기간·갱신·이탈」) | 전송 조건이 집행 목록·재전송 기한뿐이라 이탈·삭제 뒤 PENDING 승인(갱신·첫 승인)·ISSUING 발급을 그대로 보냈다(codex 2회차 2번) | 전송 기록 TX 를 root → attempt/setup 순서로 잠그고, **한 번도 안 보낸** 것은 청구 세대가 바뀌었거나 새 권한 금지면 보내지 않고 attempt FAILED·setup CANCELED(`CHARGE_HALTED`)로 닫는다. PG 효과가 없어 슬롯을 비워도 안전. 이미 보낸 것의 조회·결과 반영은 그대로(→ 보상 환불) (APP-1556) |
| 환불 표의 paymentKey(11 §8) | 주요 컬럼에 원 결제 키가 없음 | 환불 행에 두지 않고 원 attempt 를 읽는다(복합 FK 로 같은 root·계약). 취소 열쇠는 APP-1585 부터 paymentKey 가 아니라 원 attempt 의 주문번호·승인 시각이다. `requires_manual_review`·`error_code` 를 attempt 와 같은 뜻으로 더했다 (APP-1557) |
| 늦은 환불 결과가 새 재구독을 끝내지 않음(11 §8) | 보상 환불은 root 의 current_paid_cycle 이 원 cycle 일 수 없다(지급 전이라) | 가드는 넣었지만 COMPENSATION 경로에서는 새 구매 가드(미정산 환불이면 거절) 때문에 재구독이 환불 확정 뒤에만 가능하다. 가드가 실제로 갈리는 경우는 OPERATOR 환불(APP-1559) (APP-1557) |
| 부분 취소·금액 모순 격리 | `CancelCompleted` 에 금액이 없음 | 어댑터가 전액이 아닌 취소를 Completed 로 주지 않는다(fake 는 Unknown). 반복 한도(`recovery-claim-limit`)를 넘으면 수동 확인으로 격리 (APP-1557) |
| 공간 삭제의 청구 중단은 담당자일 때 | 삭제는 멤버 전원 이탈이라 담당자 판정이 무의미 | `WORKSPACE_DELETED` 는 담당자와 무관하게 첫 이벤트에서 세대+1·갱신 중단·새 권한 금지 (APP-1556) |
| PG 포트 계약(17) | 카드 등록이 결제창이 아니라 카드 정보 제출이다(나이스페이 정기결제) | `BillingProviderPort.issueBillingKey`(카드 정보로 빌키 발급) 하나. 아래 「PG 포트」 (APP-1600) |
| test 프로필 fake 어댑터 | 시험 PG 대역과 운영 FAKE 어댑터가 같은 provider 로 겹침 | test yml 의 `billing.fake.enabled` 를 false 로. 시험은 `support/billing/ScriptedBillingProvider` 한 벌이고 실제 어댑터와 같은 계약(선언한 `merchantScope` 와 다른 scope 의 요청은 보내지 않고 Unknown, 시험 끝 검사에서 실패)을 따른다. 승인·취소 시각은 대역의 시계(`clock`, 시험이 바꾼다)로 찍고, 승인 조회는 주문번호 + 전송 날짜·그 다음 날·전날(KST), 취소·취소 조회는 주문번호 + 원 승인 날짜(KST)로 찾는다 — 날짜가 틀리면 못 찾는다(V04 27번) (APP-1556) |
| 집행 목록은 「새로 시작할 수 있는가」만 가른다 | 목록이 worker 의 claim·전송 직전 검사·보상 환불 예외·사용량 조기 반환까지 번져 「목록에서 뺀 뒤」의 경우가 계속 생겼다(적대적 리뷰 지적 6건) | 목록을 보는 곳은 새 구매 시작(등록 생성 purpose=PURCHASE 의 `requireEnforced`)·녹음 시작의 사용량 대상(`prepare`)·조회의 `enforced`·`START_PURCHASE` 뿐이다. 이미 생긴 행(발급·승인·환불·갱신·키 삭제)과 기존 구독의 명령·조회는 목록과 무관하다. worker 는 목록이 비어도 결제 root 행이 있으면 돈다 — 목록도 결제 root 행도 없으면 tick 마다 존재 확인 한 번(`BillingWorkerGate`)으로 끝난다 (APP-1556, APP-1582 에서 좁힘, 2026-11-12 worker·명령·조회를 목록에서 뗌) |
| 재전송 판정 시각 | tick 시작 시각으로 판정해 조회 뒤 기한 밖 재전송이 가능했음 | 재전송 기한이 없다(APP-1585) — 승인은 시도마다 한 번만 보내고, 전액 취소는 조회해서 아직이면 다시 보내며, 카드 등록은 확인(읽기)이라 다시 해도 된다. 전송 직전 판정(청구 중단)은 전송 기록 TX 안에서 잠근 행과 `Clock` 의 현재 시각으로 본다 |
| 실패 cycle 의 상품·동의 조건 변경(19) | 카드 제출(선점)이 contractId 만 비교하면 옛 금액 cycle 을 재사용한다 | 열린 구매 cycle 은 이제 발급 거절 등으로 시도 없이 남은 것뿐이다(승인 확정 거절은 그 자리에서 닫는다, 2026-11-11). plan snapshot 이 같으면 이어 쓰고, 다르면 확정 실패만 있고 미정산·수동 확인·승인이 없을 때만 ABANDONED 로 닫고 새 cycle. 아니면 `BILLING_STATE_CHANGED` (APP-1556, codex 1회차 3번) |
| tick 은 TX 밖 | 상위 TX 안에서 불리면 claim·HTTP·결과가 한 TX 가 됨 | Run·Recover·Expire 진입에서 활성 TX 면 `IllegalStateException`. 시험 PG 대역은 TX 안 호출을 실패로 센다 (APP-1556, codex 1회차 7번) |
| 등록 생성 201 | 같은 키 재전송·본인 진행 중 등록도 같은 엔드포인트 | 새로 연 등록 201, 재전송·진행 중 200. requestKey 는 본문 필드. 응답에 `statusUrl`. PG 를 부르지 않는다 (APP-1556·APP-1600) |
| 상품의 결제 주기 | 상품 설정에 주기 필드가 없음 | 응답 `product.billingInterval` 은 DTO 상수 `MONTH` (APP-1556) |
| worker 전용 풀 하나 | `@Scheduled` 전용 풀은 하나를 둘이 나눠 쓰지 못함(`PackageLayoutTest`) | 실행·복구·갱신 tick 마다 풀 하나(`billingExecuteScheduler`·`billingRecoverScheduler`·`billingRenewScheduler`, 크기 1) (APP-1556). 승인 복구 tick 은 `billingChargeRecoverScheduler`(크기 1, APP-1687). 등록 만료는 복구 tick 끝에서 돈다(전용 풀·`billing.tick.sweep-interval` 없음, APP-1582) |
| 유료 상품의 녹음 제공량 | grant·plan snapshot 이 양수 제공량을 요구했음(fixture 1,000분) | 제품 결정 「유료는 녹음 무제한」. `V20261112_2219` 로 `recording_allowance_ms` NULL 을 PAID 만 허용(FREE 는 양수 필수), plan snapshot 의 제공량도 null. 무제한 판정은 제공량 null 하나 (APP-1556·APP-1562) |
| PG 호출 경계 로그 | 공용 `OutboundHttpLoggingInterceptor` 가 실제 경로를 남겨 승인 경로 `/v1/billing/{billingKey}` 의 빌링키가 로그에 남음 | PG 어댑터(fake·나이스페이)는 공용 인터셉터를 빼고 `billing/infra/BillingPgHttpLog`(경로 템플릿·상태 코드·소요 ms, `outbound.calls` 지표 유지)를 건다 (APP-1557·APP-1558) |
| 조회로 확정된 승인의 금액 | 어댑터의 `findCharge` 는 원 금액을 모름 | 결과 반영(`ApplyChargeResultHandler`)이 승인·조회 어느 경로든 원 attempt 금액과 대조해 다르면 `AMOUNT_MISMATCH` 수동 확인·지급 없음 (`RecoverBillingTickServiceIT`) (APP-1556) |

## 패키지와 규칙

- `core/.../billing/domain` 모델·상태·전이, `billing/application` Service(유스케이스 1개=1 Service, `operator fun invoke`)·Handler·Port·Repository 인터페이스.
- `persistence/.../billing/infra/persistence` 엔티티·Impl, 마이그레이션 `persistence/src/main/resources/db/migration/V{yyyyMMdd}_{HHmm}__*.sql`.
- `api/.../billing/presentation/api` 컨트롤러·DTO, `presentation/scheduler` tick, `infra/<pg>` 어댑터.
- application 이 읽는 설정은 `core/.../shared/infra/BillingProperties.kt`.
- 새 예외는 `ErrorTypeMapping.kt`, 외부 노출 enum 은 `ExposedEnumContractTest`, 코드가 이름으로 판정하는 제약은 `DbConstraint.kt` 에 등록.
- 저장소의 `AGENTS.md`·`harness/rules/*` 를 따른다. 커밋 제목은 `feat: 한글 요약`.

## 상태와 허용 전이

- subscription: `FREE → ACTIVE → ENDED`, `ENDED → ACTIVE`(새 구매), `ACTIVE → PAST_DUE → ACTIVE|ENDED`(미납 유예, APP-1623 — 갱신 승인이 확정 거절되면 `PAST_DUE`, 유예 끝 `past_due_ends_at` = 거절 확정 시각 + `billing.past-due-grace`. 유예 중 새 카드의 재청구가 승인되면 `ACTIVE`, 유예가 끝나면 `ENDED/UNPAID`, 해지하면 `ENDED/EXPIRED`). 문자열 ACTIVE 만으로 권한을 주지 않고 grant 로 판정. 종료 사유: `EXPIRED`(해지 예약·청구 중단·상품 버전 변경·수단 없음으로 기간 끝, 미납 유예 중 해지), `UNPAID`(갱신 승인이 확정 거절된 뒤 미납 유예가 끝남), `REFUNDED`(지금 유료 cycle 환불). ACTIVE 안의 `cancel_at_period_end` 는 해지 예약(재개로 풂)이자 청구 중단 표시다(APP-1559).
- contract: 상태가 없다(불변). root 가 지금 쓰는 계약은 `billing_subscriptions.active_contract_id` 하나다. **미정산이 없는 Free·종료 root 가 새 구매(등록 생성 purpose=PURCHASE)를 시작할 때 붙은 계약의 상점·모드가 지금 어댑터의 `merchantScope` 와 다르면 새 계약을 붙인다**(D04 8번, `BillingCommandHandler.contractOf`) — 옛 계약과 그 거래는 남는다. 유료(ACTIVE) 구독의 계약은 바꾸지 않는다(카드 교체는 원 계약). 계약 상태가 없어 RETIRED 가 없다(APP-1582). provider(FAKE/NICEPAY, DB CHECK)·mode(TEST/LIVE)·merchant_id 불변. PG 는 나이스페이(포스타트)다(APP-1600). 나이스페이 계약의 merchant_id 는 그 상점의 client key 다.
- cycle: `OPEN → PAID → REFUNDED`, `OPEN → ABANDONED`. root 당 OPEN 하나.
- attempt: `PENDING → PROCESSING → SUCCEEDED|FAILED|UNKNOWN`, `UNKNOWN → PROCESSING`(조회 복구 claim) `→ SUCCEEDED|FAILED`. `PROCESSING → PENDING` 은 **「보내지 못했음」 전용**이다(승인 요청이 PG 에 닿지 않은 것이 확실함 — 전송 기록을 지우고 다음 실행 tick 이 같은 시도를 다시 보낸다, D04 2번). UNKNOWN 을 사람이나 TTL 이 FAILED 로 바꾸지 않는다. cycle 당 효과 슬롯(PENDING/PROCESSING/UNKNOWN/SUCCEEDED) 하나.
- setup: `CREATED → ISSUING → ISSUED|ISSUE_REJECTED|ISSUE_UNKNOWN`, `CREATED → CANCELED|EXPIRED`. 진행 중은 CREATED·ISSUING 둘이고 root 당 하나다. ISSUING 은 카드 제출 한 건이 선점한 동안이고 TTL 이 아니라 리스(`billing.lease`)로 닫는다 — 결과를 반영하지 못하고 리스가 지나면 ISSUE_UNKNOWN. ISSUED·ISSUE_REJECTED·ISSUE_UNKNOWN·CANCELED·EXPIRED 는 끝이다(아래 「카드 등록」).
- method: `CANDIDATE → ACTIVE → RETIRED|REVOKED`. root 당 ACTIVE 하나.
- refund: `PENDING → PROCESSING → SUCCEEDED|FAILED|UNKNOWN`, `UNKNOWN → PROCESSING`(조회 복구 claim) `→ SUCCEEDED|FAILED`. UNKNOWN 을 FAILED 로 바꾸는 경로 없음. origin OPERATOR/RECONCILIATION/COMPENSATION. 승인 한 건당 효과 슬롯(PENDING/PROCESSING/UNKNOWN/SUCCEEDED) 하나(origin 합산, `uq_billing_refunds_effect_slot`). FAILED(PG 확정 거절)는 수동 확인을 세운다 — 운영자가 `NOT_COMPLETED` 로 끝내면 FAILED 는 효과 슬롯 밖이라 같은 승인에 운영자 환불을 다시 걸 수 있다(APP-1576).
- grant: `ACTIVE → REVOKED`. 만료는 UPDATE 하지 않고 조회 때 `[starts_at, ends_at)` 로 판정. 출처 FREE/PAID/RENEWAL_PENDING(갱신 승인의 결과 대기 — 유예가 아니다, 2026-11-12 `GRACE` 에서 이름을 바꿈, APP-1559 — **그 갱신 cycle 이 OPEN 인 동안만 유효**하고 `ends_at` 은 보지 않는다, 2026-11-11). 무기한 지급은 없다(`ends_at` NOT NULL). 만드는 코드가 없던 `LEGACY_ACCESS`·`TEST` 는 2026-11-12 지웠다.

## 잠금 순서

- 명령 TX: workspace 행(`WorkspaceMemberChangeHandler.lock`) → 멤버·ADMIN 확인 → subscription `FOR UPDATE` → cycle → attempt/refund.
- 결과 TX: subscription `FOR UPDATE` → cycle → attempt/refund → grant. workspace 를 나중에 잠그지 않는다.
- 이탈 구독자: 이미 workspace 가 잠긴 TX 안에서 subscription 을 잠근다(명령과 같은 순서).
- 외부 HTTP 는 어떤 TX·행 잠금 안에서도 하지 않는다. `claim TX(상태→PROCESSING, claim_generation+1, lease_until) → HTTP → 결과 TX(claim_generation 일치 확인)`.
- 결과 TX 는 claim_generation 이 달라도 **PG 가 확정한 사실(승인·거절)** 은 버리지 않는다. 이미 같은 사실이 반영됐으면 무효과로 끝낸다. 예외는 망취소 뒤의 결과다 — 지금 claim 세대일 때만 반영한다(「첫 구매 망취소」, APP-1687).
- `…ForUpdate` 저장소는 잠근 뒤의 DB 상태를 돌려준다(이미 관리 중인 엔티티는 다시 읽는다). 결과 TX 는 root 를 잠그기 전에 엔티티를 올리지 않고 식별자만 읽는다 (APP-1556, codex 1회차 1번).

### DB 가 강제하는 것 / 서비스 잠금이 강제하는 것

- DB: 상태 값·짝 열의 동시 존재와 순서(CHECK), 같은 root·같은 계약(복합 FK), root 당 OPEN cycle·cycle 당 효과 슬롯·진행 중 등록 하나(부분 UNIQUE), PAID grant 의 출처 시도가 같은 root 의 시도일 것(FK).
- 서비스(결과 TX 의 root → cycle → attempt 잠금): PAID grant 의 출처 시도가 **SUCCEEDED 일 것**, SUCCEEDED 가 역행하지 않을 것(도메인 전이표). 다른 표를 읽는 CHECK·트리거는 두지 않는다 — codex 1회차 6번은 이 범위로 기각.
- **환불 금액 상한은 DB 가 아니라 서비스가 지킨다.** `billing_refunds` 의 CHECK 는 금액이 양수인지만 보고, 원 승인 금액을 넘는 행도 DB 는 받는다. 서비스는 전액 환불만 만든다(환불 금액 = 원 attempt 금액, 부분 환불 없음). 효과 슬롯 UNIQUE 가 승인 한 건당 진행 중·성공 환불을 하나로 막는다 (codex 3회차 주장 C).

## PG 포트

`BillingProviderPort`(provider 별 구현, `ProviderScope(provider, mode, merchantId)` 로 선택):

- `issueBillingKey(scope, orderId, card) → Issued(billingKey, maskedCard) | Rejected(code) | Unknown` — 카드 정보(`CardCredentials`, `toString` 은 가린다)로 빌키를 발급한다. orderId 는 등록 id 다. **결과를 잃으면 다시 부르지 않는다**(카드 정보를 보관하지 않고, 발급된 빌키를 다시 읽을 길이 없다). 발급마다 새 키다. `maskedCard` 는 PG 가 준 카드사 이름과 제출한 번호의 끝 4자리(`****1234`)뿐이다.
- `charge(scope, billingKey, orderId, orderName, amount) → Approved(paymentKey, approvedAt, amount) | Declined(code) | Unknown | NotSent` — 멱등키가 없다. **시도마다 한 번만 부른다.** `NotSent` 는 승인 요청이 PG 의 승인 처리에 닿지 않은 것이 확실할 때만(연결 수립 실패, 승인 앞 단계 실패)이고 승인 요청의 결과에만 있다. 읽기 시간 초과·5xx·해석할 수 없는 응답은 계속 Unknown.
- `findCharge(scope, orderId, dispatchedAt) → Approved | Declined | NotFound | Unknown` — 열쇠는 **주문번호 + 첫 전송 시각**이다(나이스페이 주문번호 조회는 주문일자가 필수다). NotFound 는 실패 확정이 아니다.
- `cancel(scope, orderId, approvedAt, amount, reasonCode) → Canceled(transactionKey, canceledAt) | Rejected(code) | Unknown`, `findCancel(scope, orderId, approvedAt, amount) → Canceled | Rejected | NotFound | Unknown` — 열쇠는 **원 승인의 주문번호 + PG 가 알려 준 승인 시각**(`billing_payment_attempts.approved_at`)이다. `paymentKey`(나이스페이 tid)는 저장만 하고 포트의 열쇠로 쓰지 않는다 — 취소에 tid 가 필요한 PG 는 어댑터가 주문번호 조회로 얻는다. 「이미 취소」 거절은 어댑터가 거절로 닫지 않고 조회로 확정한다(취소돼 있으면 Canceled, 아니면 Unknown).
- 시각을 PG 의 날짜 꼴로 바꾸는 것은 어댑터의 일이다(D04 3번). fake·나이스페이 어댑터는 KST 날짜로 바꾸고, 승인 조회는 전송 날짜, 그 다음 날, 전날을 차례로 본다(자정 경계 — 전날은 서버 시계가 PG 보다 조금 빨라 자정 직후에 보낸 승인이 PG 에서 전날로 잡힌 경우). 나이스페이 취소·취소 조회는 원 승인 날짜와 그 전날을 본다(주문일자가 승인 시각보다 하루 앞설 수 있다).
- `deleteBillingKey(scope, billingKey) → Deleted | Unknown`(APP-1559). fake 는 200·404 `NOT_FOUND_BILLING_KEY`, 나이스페이는 `0000`·`A126`(이미 삭제됐거나 없는 빌키)을 Deleted.
- `testPaymentNotice(scope) → TestPaymentNotice?` — 시험 결제가 실제 카드에 무엇을 하는가를 **어댑터가 선언한다**(D04 9번, 모드로 추론하지 않는다). fake 는 모드와 상관없이, 나이스페이는 샌드박스(TEST)에서 `SIMULATED_NO_CHARGE`, 나이스페이 운영(LIVE)은 null. 등록 생성이 setup 에 굳히고 요금제 조회도 같은 값을 보인다(`BillingProviderRegistry.testPaymentNoticeFor`).
- `merchantScope` — 어댑터 자격증명이 가리키는 상점(fake: `FAKE·TEST·billing.fake.merchant-id`, 나이스페이: `NICEPAY·billing.nicepay.mode·client key`). 새 contract 의 scope 이자 요청 검증의 기준인 **한 값**이고, 요청 scope 가 다르면 전송 없이 Unknown + WARN. 상점 id 가 비면 어댑터 생성이 실패해 기동하지 않는다 (APP-1556·APP-1558).
- 타임아웃·연결 끊김(연결을 맺은 뒤)·5xx·408·409(처리 중·주문번호 중복)·429·해석 불가 응답은 전부 Unknown. 확정 거절은 허용 코드 + 문서의 HTTP 상태 조합일 때만이고, 조회의 실패 확정은 응답 orderId 가 요청과 같을 때만이다 (APP-1558). 나이스페이 코드 가르기는 아래 「나이스페이 연결 코드」.

복구(APP-1585, 근거 `결제-기능-추가/조사/D04-…`):
- **승인**: 승인 시도의 복구는 결제 승인 복구 전용 tick(아래 「worker」 ⑥, APP-1687)이 한다. 전송 기록(`first_dispatched_at`)이 있는 시도는 다시 보내지 않고 `findCharge` 만 한다. 그 결과(승인·거절·못 찾음·불명)를 그대로 결과 TX 에 넘기고, 못 찾음·불명은 UNKNOWN 으로 남아 다음 복구가 다시 조회한다(아래 「결과 불명 승인의 조회 일정과 수동 확인」). PG 에 멱등키가 없어 같은 주문번호 재전송이 두 번 청구되지 않는다는 보장이 없기 때문이다. 첫 구매의 조회가 「없다」고 답하면 정해진 시각 안에서 나이스페이 망취소(`POST /v1/payments/netcancel`)로 닫는다(아래 「첫 구매 망취소」). 갱신은 망취소하지 않고 승인 한 번·조회로 확정한다. `NotSent` 는 결과 TX 와 같은 줄(root → attempt)·같은 `claim_generation` 확인으로 전송 기록을 지우고 PENDING 으로 되돌린다. 처음 예정 시각을 그대로 두어 새 한도를 만들지 않는다 — 오래 못 보내면 결제 이상 감시의 `stalledAttemptCount`(`next_attempt_at` 이 `billing.watch.stale-after` 넘게 지난 PENDING)가 잡는다. 보낼 준비(수단의 빌링키 암호문 확인·복호화·포트 해석)는 전송 기록 TX 안에서 `recordDispatch` 앞에 한다 — 준비가 실패하면 TX 가 되돌려져 전송 기록이 남지 않고, 시도는 집힌 채 리스가 지나 복구 tick 이 조회가 아니라 전송을 다시 시도한다(포트 호출 **도중**의 예외는 보냈을 수 있으니 전송 기록을 남긴다). 준비가 계속 실패하면 복구가 리스마다 다시 집으므로 감시는 리스가 아니라 예정 시각으로 센다(「worker」 결제 이상 감시).
- **결과 불명 승인의 조회 일정과 수동 확인**(2026-11-13, APP-1600 · 2026-11-19, APP-1687): 첫 구매·갱신 모두 승인 결과 불명은 「타임아웃 30초 + 조회 30초」 안에 결론을 낸다. 결과 불명을 **처음** 기록할 때 다음 조회는 그 자리(지금)다 — 다음 승인 복구 tick(5초)이 곧바로 본다. 그 뒤는 **첫 전송 기준**이고 이번 조회의 답으로 갈린다. PG 가 「없다」고 답했으면(`PG_NOT_FOUND`) `billing.charge-fast-lookup-interval`(5초) 간격으로 보고 `billing.net-cancel-after` 시각을 반드시 한 번 본다(간격의 배수가 아니어도). 그 뒤와, PG 에 물어보지 못한 결과 불명(`PG_RESULT_UNKNOWN`)은 `unknown-recheck` × 3·6·10(기본 3·6·10분), 그 뒤 × 10 간격이다(`BillingProperties.nextChargeLookupAt`). 지난 시각을 몰아서 보지 않고 지금 뒤의 첫 시각으로 넘어간다. 2026-11-14~19 에는 이른 조회 45·75·105초(`billing.early-charge-lookups`, 지움)였다. 집은 횟수(`claim_generation`)와 무관하고, 다음 조회가 `unknown-alert-after` 경계나 자동 확인이 끝나는 시각(첫 전송 + `billing.net-cancel-window`)을 넘으면 그 시각에 맞춘다. 결과 불명 WARN `결제 승인 결과 불명` 과 지표 `billing.charge.results{outcome=unknown}` 은 처음 결과 불명이 될 때 한 번이다(이미 결과 불명이던 시도의 재확인은 세지 않는다 — 시도에 남은 결과 불명 코드로 가린다. 집으면 UNKNOWN 이 PROCESSING 으로 바뀌어 상태로는 못 가린다). **자동 처리는 첫 전송 뒤 `billing.net-cancel-window`(1시간)까지만이다**(2026-11-19 결정): 1시간이 지나도 확정되지 않은 시도는 다음 조회 시각을 비워(`next_attempt_at` NULL) 복구 대상에서 빼고, 수동 확인을 세우며 WARN `결제 승인 자동 확인 종료: attemptId, reason` 한 줄을 남긴다. 결과 불명(UNKNOWN)과 효과 슬롯은 그대로이고 감시의 한 시간 재알림도 그대로다. 그 뒤는 운영자 확정과 다음 날 거래 대사(목록에 승인이 보이면 대사가 단건 조회로 확정)가 맡는다. 수동 확인은 집은 횟수가 아니라 시간으로 선다 — 전송 기록이 있는데 확정되지 않은(PROCESSING·UNKNOWN) 승인이 첫 전송 뒤 `billing.unknown-alert-after`(기본 10분)를 넘기면 결제 이상 감시(감시 tick, 아래 「worker」)가 한 번의 UPDATE 로 `requires_manual_review` 를 세우고 건마다 WARN `결제 승인 결과 불명: …, manualReview=true, reason=…` 한 줄을 남긴다. 조회가 돌았는지·집었는지(PG·DB 장애)와 무관하고, 허용 지연은 감시 주기 하나(`billing.tick.watch-interval`, 기본 30초)다. 수동 확인이 선 뒤에도 자동 확인이 끝나기(1시간) 전까지 조회는 이어 가고 승인·거절이 확정되면 풀린다. 첫 전송이 없는 시도(보류·「보내지 못했음」)는 대상이 아니다. 시도에 남는 코드가 결과 불명의 종류를 가른다 — `PG_NOT_FOUND`(PG 가 조회한 모든 날짜에서 「없다」고 답함 — 나이스페이는 세 날짜 모두 HTTP 404 + `U107`)와 `PG_RESULT_UNKNOWN`(물어보지 못했거나 답을 못 읽음: 승인 응답 유실·통신 실패·5xx·해석 불가·다른 코드가 하나라도 섞임). 둘 다 승인이 없다는 증거가 아니라 UNKNOWN·조회 계속으로 가고(다음 조회 간격만 다르다), 결과 불명 WARN 의 `reason=` 에도 같은 값이 실린다.
- **승인 전송 보류**: 승인 응답이 결과 불명이면 다음 승인 전송을 쉰다(`ChargeSendPause`, 연속 n 번째면 `recheckAfter(n)` = 1분 × min(n, 10), WARN `결제 승인 전송 보류 완료: consecutiveCount=…, pauseSeconds=…`). PG·상점 설정이 아플 때 결과 불명(수동 확인으로 갈 수 있는 상태)이 예정된 승인 수만큼 생기는 것을 막는다 — 쉬는 동안 실행 tick 은 승인을 집지 않고(세대가 오르지 않는다, 환불은 그대로), 묶음 도중 보류가 시작되면 남은 시도는 전송 기록 TX 에서 보내지 않고 PENDING 으로 되돌린다(예정 시각 그대로, 처리 건수에 세지 않음). PG 의 확정 결과(승인·거절)가 오면 풀리고, 「보내지 못했음」·조회 복구·운영자 확정은 보류와 무관하다. 인스턴스마다 따로 센다(공유 저장소 없음).
- **환불(전액 취소)**: 전송 기록이 있으면 먼저 `findCancel`. 취소·거절이면 반영, **못 찾음(아직 취소 아님)이면 취소를 다시 보내고**, 불명이면 UNKNOWN 으로 둔다. 다시 보내는 것은 수동 확인이 서기 전까지다 — 복구 한도를 넘겨 수동 확인이 선 환불은 못 찾음도 UNKNOWN 으로 두고 조회만 이어 간다. 전액 취소는 두 번 보내도 두 번 환불되지 않는다(두 번째는 「이미 취소」 → 조회로 확정).
- 조회도 불명이면 UNKNOWN 유지, 반복 한도를 넘으면 `requires_manual_review=true` 만 세우고 슬롯은 유지한다. 그 뒤 일반 복구나 거래 대사가 PG 확정 사실을 반영하면 결과 TX 가 그 수동 확인을 내린다(승인은 `ApplyChargeResultHandler.settle`, 환불은 `Refund.succeed`) — 확정된 거래가 사람이 풀 때까지 새 청구를 막지 않게. 그 시도에 이어진 원격 거래가 모순으로 격리돼 있으면(`LOOKUP_EXHAUSTED` 제외) 남기고, 금액 모순은 반영 중에 다시 세운다(APP-1582).

## 카드 등록 (APP-1600)

- 등록 열기(`POST …/billing/setups`)는 금액·상품·동의 조건을 굳힐 뿐 PG 를 부르지 않는다(CREATED). 이어서 **등록을 연 사람이며 지금 ADMIN 인 사람**이 카드를 제출한다(`POST …/setups/{setupId}/card`). 남의 등록·다른 공간 경로의 등록은 404 `BILLING_SETUP_NOT_FOUND`.
- 카드 제출(`SubmitBillingCardService`)은 요청 스레드에서 세 토막이다.
  1. 선점 TX(workspace → root → setup → cycle): CREATED 만 ISSUING 으로 옮기고 리스(`billing.lease`)를 건다. 같은 등록의 동시 제출·중복 클릭은 workspace 잠금 뒤에 줄 서 하나만 선점하고, 나머지는 PG 를 부르지 않고 지금 상태(ISSUING·ISSUED 등)를 200 으로 받는다. 만료됐으면 EXPIRED 로 닫고, 같은 root 에 미정산 승인·환불이 있으면 409 `BILLING_IN_PROGRESS`. 구매면 같은 계약·같은 조건의 OPEN cycle 을 잇거나(조건이 다르면 확정 실패만 있을 때 ABANDONED 로 닫고) 새 cycle 을 연다 — 아니면 409 `BILLING_STATE_CHANGED`. 이 판정을 모두 지난 마지막에 **제출 시도 상한**(card testing 방어, `billing.card-attempt`: 사용자당 10분 5회·공간당 1시간 10회, Valkey 시간 칸 `INCR`, 키는 TSID 만)을 센다 — 넘으면 PG 를 부르지 않고 이 TX 를 되돌려(등록은 CREATED 그대로) 429 `BILLING_CARD_RATE_LIMITED`, INFO `카드 제출 거절: reason=rate_limited, scope=user|workspace`. PG 발급까지 간 제출(발급·거절·불명)만 세고 400·409·진행 중 200 은 세지 않는다(`SubmitBillingCardServiceIT`·`BillingControllerApiTest`).
  2. **TX 밖에서** `issueBillingKey` 를 한 번 부른다.
  3. 결과 TX(`ApplyIssueResultHandler`, root → setup → cycle). setup 이 ISSUING 이 아니면(리스가 지나 닫힘) 무효과.
     - `Issued` → ISSUED + 수단 ACTIVE(빌키 암호문, 카드 표시값은 카드사 이름·끝 4자리). 기존 ACTIVE 수단은 RETIRED 로 내리고 그 키의 삭제 의도를 남긴다. 구매면 첫 승인 A1 을 PENDING 으로 만든다 — 보내는 것은 실행 tick 이고, 이 결과 TX 가 커밋된 뒤 실행 tick 을 한 번 깨운다(아래 「worker」).
     - `Rejected` → ISSUE_REJECTED(정제한 코드). 수단·승인 시도를 만들지 않는다. 사용자는 새 등록부터 한다(`START_PURCHASE`).
     - `Unknown` → ISSUE_UNKNOWN(WARN `결제 카드 발급 결과 불명: …`). 다시 보내지 않는다. 사용자는 새 등록부터 한다 — 한 카드로 빌키를 여러 개 만들 수 있어 다시 등록해도 된다.
     - 등록을 연 뒤 청구가 멈췄거나(결제자 이탈·강등·공간 삭제 — 그 경우 CREATED 등록은 청구 중단 리스너가 `RESPONSIBLE_LEFT` 로 이미 닫는다) 교체할 구독이 더는 유료가 아니거나 **등록자가 지금 그 공간의 ADMIN 이 아니면**(2026-11-12, 등록자만 떠나면 청구는 멈추지 않으므로 결과 TX 가 root 를 잠근 뒤 멤버십을 다시 읽는다 — 떠난 사람의 카드로 청구하지 않는다) setup 은 ISSUED 로 남기되 새 수단을 ACTIVE 로 두지 않고(CANDIDATE) 같은 TX 에서 그 수단의 빌링키 삭제 의도를 남긴다. 첫 승인도 만들지 않는다.
- 선점한 요청이 결과를 반영하지 못하고 죽으면(프로세스 종료) 리스가 지난 뒤 복구 tick 끝의 `ExpireBillingSetupsHandler` 가 ISSUE_UNKNOWN 으로 닫는다(WARN `reason=lease_expired`). 그 뒤 늦게 온 결과는 무효과다.
- **수단마다 자기 빌키다.** 같은 카드를 다시 등록해도 새 키·새 수단이다. 수단이 없어지면(RETIRED·REVOKED) 그 키를 PG 에서 지운다(「빌링키 삭제」).

## 카드 정보 취급 (APP-1600)

- 카드번호·유효기간·생년월일(또는 사업자등록번호)·비밀번호 앞 2자리는 카드 제출 요청을 처리하는 동안 **메모리에만** 있다. DB 의 어떤 열에도, 로그·추적·예외 메시지·응답·outbox 에도 남기지 않는다. 요청 DTO(`SubmitBillingCardRequest`)·값 객체(`CardCredentials`)의 `toString` 은 가린다. 남는 것은 수단의 카드 표시값(카드사 이름, `****` + 끝 4자리)뿐이다.
- 서버 검증(요청 DTO): 카드번호 숫자 14~16자리(나이스페이 `cardNo` 상한 16)·Luhn, 유효기간 월 `01`~`12`·연 2자리, 생년월일 6자리 또는 사업자등록번호 10자리, 비밀번호 앞 2자리. 실패는 400 `BAD_REQUEST` 이고 `details` 에는 제약이 선언한 문장만 실린다(입력값 없음). 전역 예외 핸들러는 예외 메시지를 로그에 싣지 않는다.
- 요청 본문을 기록하는 장치는 없다(앱 접근 로그 없음, OTel 서버 스팬은 본문을 싣지 않는다). 나이스페이로는 `encData`(암호문)로만 나간다.
- 시험: `SubmitBillingCardServiceIT` 가 카드 제출 뒤 `billing%` 표 전체를 `row_to_json` 으로 훑어 카드번호·생년월일이 없고, 루트 로거로 모은 로그에 카드번호·비밀번호가 없음을 본다. `NicepayBillingProviderIT` 가 어댑터 로그에 카드번호·`cardPw`·빌키·시크릿·`encData` 가 없음을 본다.

## 나이스페이 연결 코드 (APP-1600)

근거는 공식 매뉴얼 사본(`결제-기능-추가/조사/자료/nicepay/`, 신 API `/v1`). 빌링 문서(`payment-subscribe`)는 2026-11-12 공식 저장소에서 지워졌고 사본은 그 직전 판이다 — 호출은 `api/.../billing/infra/nicepay/NicepayBillingProvider` 한 파일에 모아 다른 문서(표준 API)로 갈아 끼울 때 그 파일만 바꾼다.

- 켜기: `billing.nicepay.client-key` 가 비지 않을 때만 어댑터 빈이 생긴다(`billing.nicepay.secret-key` 32바이트가 아니면 기동 실패). 호스트는 `billing.nicepay.mode` 로 정한다 — TEST `https://sandbox-api.nicepay.co.kr`, LIVE `https://api.nicepay.co.kr`(`common_test.md`·`common_preparations.md`). 인증은 `Authorization: Basic base64(clientKey:secretKey)`(`common_api.md`). 키 값은 로그에 남기지 않는다(`NicepayProperties.toString` 은 모드·호스트만).
- HTTP: JDK `HttpClient`(HTTP/1.1, 리다이렉트 안 따름), 연결 5초·읽기 30초(`common_preparations.md` 「타임아웃 정보」). 자동 재전송을 하지 않는다(POST 는 `jdk.httpclient.enableAllMethodRetry` 기본값 꺼짐). 경계 로그는 `BillingPgHttpLog`(경로 템플릿). PG 호출 구간은 추적 스팬을 만들지 않는다 — 경로에 빌링키가 있어, 그 구간만 샘플링되지 않은 부모를 두고 부모 기준 샘플러(에이전트 기본)가 스팬을 버리게 한다(`OtelTraceSamplerTest` 가 배포 설정의 샘플러를 지킨다).

| 호출 | 요청 | 성공 |
| --- | --- | --- |
| 빌키 발급 | `POST /v1/subscribe/regist` `{encData, orderId(=등록 id), encMode:"A2"}`. `encData` = hex(AES256/CBC/PKCS5Padding(`cardNo=…&expYear=YY&expMonth=MM&idNo=…&cardPw=…`)), 키 SecretKey 32바이트·IV 앞 16바이트(문서가 주는 두 방식 가운데 더 강한 쪽) | `resultCode=0000` + `bid` + 응답 orderId 일치 |
| 빌키 승인 | `POST /v1/subscribe/{bid}/payments` `{orderId, amount, goodsName, cardQuota:"0", useShopInterest:false}`(일시불) | `0000` + `status=paid` + orderId·금액 일치 → `Approved(tid, paidAt, amount)` |
| 승인 조회 | `GET /v1/payments/find/{orderId}?orderDate=YYYYMMDD`(KST, 전송 날짜 → 다음 날 → 전날) | `0000` + orderId 일치: `paid`·`cancelled`·`partialCancelled` → 승인 사실(`cancelled` 는 `canceled=true` 를 단다, 2026-11-14), `failed` → 확정 실패(`PAYMENT_FAILED`), 세 날짜 모두 HTTP 404 + `U107` → 없음(NotFound, 시도 코드 `PG_NOT_FOUND`), 그 밖(통신 실패·5xx·해석 불가·다른 코드가 하나라도 섞임) 불명(`PG_RESULT_UNKNOWN`). 유효한 승인·실패가 한 날짜라도 있으면 그것이 우선 |
| 전액 취소 | 주문번호 조회로 tid 를 얻어 `POST /v1/payments/{tid}/cancel` `{reason, orderId}`(`cancelAmt` 생략 = 전액) | `0000` + `status=cancelled`·`balanceAmt=0`·금액 일치 → `Canceled(cancelledTid, cancelledAt)`(샌드박스는 `cancelledTid=null` 이라 마지막 `cancels[].tid`·`cancelledAt` 을 쓴다). 아니면 조회로 확정 |
| 취소 조회 | 주문번호 조회 | 전액 취소면 Canceled, `paid` 면 NotFound(아직 취소 아님), 그 밖 불명 |
| 망취소 | `POST /v1/payments/netcancel` `{orderId}` 만(샌드박스는 `ediDate`·`signData` 없이 받았다) | 200 `0000`+`status=cancelled` → Canceled, 200 `2015` → AlreadyCanceled, 404 `U107` → NotFound, 그 밖(시간 초과·5xx·`2020` 유효 시간 초과·해석 불가) 불명. 「첫 구매 망취소」 |
| 빌키 삭제 | `POST /v1/subscribe/{bid}/expire` `{orderId(새로 만든 값)}` | `0000`·`A126` → Deleted. 샌드박스는 이미 지운 빌키에 `A126` 이 아니라 `9999`(일시적 오류)를 준다 — 불명으로 두고 한도 뒤 수동 확인 |

- **결과 가르기**: 성공 코드(`0000`)와 위 조건만 성공. 카드사가 거절했다는 것이 분명한 코드만 확정 거절 — 승인 `3011`(카드번호 오류)·`3021`(유효기간 오류)·`3053`(확인 불가 해외카드)·`3057`(인증 불가카드)·`3095`(카드사 실패 응답), 빌키 발급은 여기에 `F112`(유효하지 않은 카드번호)·`F118`(사용 불가 카드). 승인은 빌키가 없거나 지워졌다는 코드 `U309`(발급되지 않은 BID)·`U115`(삭제 처리된 BID)·`A124`·`A125`·`A126`·`A223` 도 확정 거절이다(HTTP 200 + 주문번호 일치, 2026-11-13) — 지운 빌키로 승인하면 샌드박스는 200 `U309`·`status=failed` 로 답하는데, 실패한 승인은 주문번호 조회에 나오지 않아(404 `U107`) 결과 불명으로 두면 조회 복구가 끝내 확정하지 못하고 수동 확인으로 갔다(갱신이면 그동안 Pro 유지). 주문번호 중복(`A127`·`P015`·`U112`)은 앞선 전송이 닿았다는 뜻일 수 있어 결과 불명이다(승인은 조회로 확정, 발급은 등록을 닫는다). 승인의 연결 수립 실패는 거부든 연결 시간 초과든 「보내지 못했음」이다 — JDK `HttpClient` 의 연결 시간 초과는 `ConnectException` 을 원인으로 안고 온다(2026-11-13 확인. 시험용 어댑터는 HTTP 클라이언트가 달라 연결 시간 초과가 결과 불명이다, 아래 fake PG 절). 상점 설정·계약 문제(`3012`·`3013`·`3014`·`F115`·`F116`·`F117`)는 카드 거절로 보이지 않게 결과 불명으로 두고 WARN `나이스페이 상점 설정 오류 응답: …, errorCode=…` 를 남긴다. 그 밖(시간 초과·5xx·해석 불가·모르는 코드)은 결과 불명이고, 승인의 연결 거부(`ConnectException`)만 「보내지 못했음」이다. 취소는 확정 거절로 닫지 않는다(조회로 확정하거나 불명 → 복구 한도에서 수동 확인).
- 응답 필드는 대소문자를 무시하고 읽는다(문서의 발급 응답 예시가 `ResultCode`·`BID` 로 표의 `resultCode`·`bid` 와 다르다). 시각은 `2023-02-14T18:41:25.000+0900` 꼴과 ISO 꼴을 모두 읽고 `0` 은 없음이다.
- 거래 목록 포트(`BillingTransactionListPort`)는 `NicepayTransactionLister` 가 구현하고 호출은 `NicepayBillingProvider.listTransactions` 에 있다(나이스페이 호출은 한 파일). **`GET /v1/transactions?date=YYYYMMDD` 는 신 API 문서에 없는 주소**라 `billing.nicepay.transaction-list`(env `BILLING_NICEPAY_TRANSACTION_LIST`)가 켜져 있을 때만 빈이 생긴다 — 공통 기본은 `false`, **prod 프로필 기본은 `true`**(운영은 켠 채 시작, 2026-11-13). 꺼져 있으면 수집이 나이스페이를 건너뛰어 거래 대사가 꺼져 있다. 자세한 것은 「거래 대사」의 「나이스페이 거래 목록」.
- 시험(`NicepayBillingProviderIT`, MockWebServer): 호출마다 요청 경로·본문·인증 헤더와 결과 가르기, 문서의 A2 암호문 예시를 같은 방식으로 풀면 문서 평문이 나옴, 발급 요청의 `encData` 를 같은 키로 풀면 문서 형식의 평문이 나옴, 자정 경계 세 날짜 조회(전송일·다음 날·전날), 로그에 비밀값 없음. 저장소 시험은 실제 나이스페이를 부르지 않는다. 샌드박스 끝에서 끝 확인은 저장소 밖 일회성 스크립트로 했다(`evidence/nicepay-sandbox-2026-11-12.md`).

## 보상 환불 (COMPENSATION, APP-1557)

- 언제: 승인이 확정됐지만 권한을 줄 수 없을 때 — 청구 세대 변경·새 권한 금지(이탈·강등·공간 삭제가 먼저 커밋), cycle 이 이미 닫힘, root 가 이미 유료, **첫 구매의 승인이 PG 에서 이미 전액 취소됨**(조회의 `canceled`, 사유 `CANCELED_AT_PG`, 2026-11-14 — 망취소나 우리 밖 취소), **망취소 의도가 남은 시도의 승인**(사유 `NET_CANCEL_REQUESTED`, 2026-11-19 APP-1687 — 「첫 구매 망취소」 6번). 금액 불일치와 의도 있는 시도의 부분 취소는 제외(수동 확인). 이미 취소된 결제의 보상 환불은 PG 에 취소를 다시 보내지 않고 끝난다 — 나이스페이 어댑터는 취소 전 주문 조회가 전액 취소면 그것으로 완료하고(조회와 취소 사이에 취소돼 취소가 거절되면 조회로 확정한다), fake 는 409 `CANCEL_UNAVAILABLE` 뒤 조회로 확정한다. 환불은 SUCCEEDED, 환불 완료 메일은 자동 취소 문장이다. 갱신의 `canceled` 는 아직 보지 않는다(지금처럼 승인으로 반영).
- **집행 목록에서 빠진 것은 보상 조건이 아니다.** 목록은 새 시작만 막는다 — 이미 보낸 승인을 조회가 확인하면 위 조건에 걸리지 않는 한 권한을 그대로 주고, 그 구독의 갱신·환불도 목록과 무관하게 이어 간다. 결과 TX 의 지급 조건에 집행 여부를 넣지 않았다 (codex 3회차 2번, APP-1582).
- 결과 TX(`ApplyChargeResultHandler`): attempt SUCCEEDED + cycle PAID(열려 있었으면) + grant 미지급 + refund PENDING(원 attempt·contract·scope·금액 고정, 행을 가리는 새 멱등키 — PG 로는 보내지 않는다, `next_attempt_at=now`). 같은 승인에 효과 슬롯의 환불이 있으면 재사용.
- worker(`CancelRefundHandler`): 실행 tick 이 PENDING 을, 복구 tick 이 리스 지난 PROCESSING·예정 시각이 된 UNKNOWN 을 집는다. claim TX → `cancel`(TX 밖, 원 승인의 주문번호·승인 시각) → 결과 TX. 복구는 `findCancel` 부터, 못 찾음이면 다시 보낸다(「PG 포트」의 복구).
- 결과 TX(`ApplyRefundResultHandler`, root → cycle → refund → grant): Completed → refund SUCCEEDED(transactionKey)·원 cycle PAID→REFUNDED·연결 PAID grant REVOKED·**root 의 current_paid_cycle 이 이 cycle 일 때만** ENDED/REFUNDED. Rejected → FAILED + 수동 확인. Unknown/NotFound → 이 claim 일 때만 UNKNOWN, 한도 넘으면 수동 확인. 이미 반영된 같은 사실은 무효과, 어긋나면 격리(`CANCEL_MISMATCH` 등).
- 공간·멤버를 읽지 않는다. 공간 삭제 뒤에도 끝까지 간다.
- 가드: 미정산(PENDING/PROCESSING/UNKNOWN)·수동 확인 환불이 있으면 새 구매(setup 생성·카드 제출)를 `BILLING_IN_PROGRESS` 로 막는다(`existsUnsettledBySubscriptionId` 가 attempt·refund 두 표를 본다). SUCCEEDED 뒤에는 새 구매 가능.
- 조회: 시도 요약(`latestAttempt`·`originAttempt`)에 `refundStatus`·`refundOrigin`(nullable), 공간 요금제 ADMIN 상세에 `detail.refundedAttempt`(가장 최근 환불이 걸린 시도). 등록 상태는 승인 뒤 환불이 걸리면 `ACCESS / PROCESSING|UNKNOWN`(보상 취소 진행 중), `ACCESS / CANCELED`(완료, START_PURCHASE), `ACCESS / ACTION_REQUIRED`(거절·격리).
- 운영자 환불(2026-11-11 「환불은 문의로만」): 아래 「운영자 전액 환불」.

## 카드 변경 (REPLACE setup, APP-1559)

- 기존 등록 흐름(`purpose=REPLACE`, 등록 열기 → 카드 제출)을 그대로 쓴다. 지금 유료(ACTIVE) 구독일 때만 열린다(아니면 409 `BILLING_STATE_CHANGED`). 발급이 성공하면 결과 TX 가 옛 ACTIVE 수단을 RETIRED, 새 수단을 ACTIVE(새 `methodVersion`, 결제자 = 등록자)로 바꾸고 **cycle·승인 시도를 만들지 않는다** — 해지 예약 상태도 그대로다. 물러난(RETIRED) 옛 수단은 같은 TX 에서 빌링키 삭제 의도를 남긴다(V03 G2).
- **카드 변경은 결제자 이전이다**(2026-11-12 확정). 새 카드를 등록한 ADMIN 이 그 뒤의 결제자가 되고, 다음 갱신부터 그 사람의 카드로 청구하며 내 결제 내역도 그 사람 쪽에 쌓인다. 옛 결제자의 카드는 RETIRED 다.
- **결제자가 떠난 뒤 이어 쓰는 길**: 결제자가 나가기·추방·탈퇴·강등으로 빠지면 청구가 멈추고(카드 REVOKED·삭제 예약, `cancelAtPeriodEnd=true`) 재개는 409 다. 유료 기간 안이면 남은 ADMIN 이 카드를 등록(REPLACE)해 결제자가 된 뒤 재개(`…/subscription/resume`)하면 다음 갱신이 이어진다(`HaltBillingOnResponsibleLeftIT` 「재개한 뒤 다시 청구가 멈추면…」). 아무도 하지 않으면 기간 끝에 `ENDED/EXPIRED` 로 Free 가 된다. 남은 ADMIN 에게는 앱 안 알림이 간다(「후속 전달」).
- 발급 거절·결과 불명·등록 취소·만료면 옛 수단이 ACTIVE 로 남는다.
- 교체 발급이 가는 사이 갱신 tick 이 옛 수단으로 PENDING 시도를 열었다면, 그 시도를 처음 보낼 때(전송 기록 TX, root 잠금 아래) 수단이 ACTIVE 가 아니면 같은 계약의 지금 ACTIVE 수단으로 시도의 수단·수단 버전을 다시 묶어 보낸다(한 번도 PG 에 닿지 않은 시도라 PG 효과가 없다). 묶을 수단이 없으면 보내지 않고 확정 거절(`NO_ACTIVE_METHOD`)로 닫는다 — 갱신이면 그 자리에서 `ENDED/UNPAID` 다. 한 번이라도 보낸 시도는 원래 수단·주문번호로만 복구한다(codex 4회차 4번).

## 빌링키 삭제 (APP-1559)

- 「의도 기록 → PG 삭제(TX 밖) → 성공하면 암호문 NULL」. 의도는 `billing_payment_methods.key_deletion_requested_at`(`V20261112_2219`)이고 ACTIVE 수단은 같은 TX 에서 REVOKED 로 내려 더 청구하지 않는다. **거래 기록(승인·환불 행)은 지우지 않는다**, 지문도 남긴다.
- 의도를 남기는 자리: 구독이 끝나는 TX(기간 만료 `EXPIRED`·미납 유예 끝 `UNPAID`·미납 중 해지 `EXPIRED`·환불 `REFUNDED`), 승인의 확정 거절 결과 TX(첫 구매는 FREE 그대로, 갱신은 미납 유예로 — 거절된 카드만 지운다), 청구 중단 리스너(**결제자** 이탈·강등, 공간 삭제 — 등록자만 떠난 경우는 결제자 카드가 그대로라 지우지 않는다), 사용자 명령, **카드 교체가 성공한 발급 결과 TX**(물러난 옛 수단, V03 G2), **늦은 발급 결과 TX**(등록을 연 뒤 청구가 멈췄거나 교체할 구독이 더는 유료(ACTIVE·PAST_DUE)가 아니면 setup 은 ISSUED 로 남기되 새 수단을 ACTIVE 로 두지 않고(CANDIDATE) 그 수단만 삭제 의도를 남긴다. 구매면 첫 승인도 만들지 않는다, codex 4회차 5번).
- worker: 복구 tick 이 `BillingKeyDeletionHandler.deleteDue` 를 부른다(공간별 집행 여부와 무관). root → method 를 잠그고 **미정산 승인·환불이 없을 때만** 보낸다(아직 안 보냈거나 「보내지 못했음」으로 돌아온 승인을 보낼 때 빌링키가 필요하다 — APP-1585 부터 결과 불명 승인은 다시 보내지 않는다). 보내기 전에 다음 시각을 리스만큼 미뤄 겹침을 줄이고(겹쳐도 삭제는 멱등), Unknown 이면 `recheckAfter(회수)` 뒤 다시, `recovery-claim-limit` 번 보내고도 모르면 `key_deletion_manual_review` 를 세워(`V20261112_2219`) 후보에서 빼고 WARN `결제 빌링키 삭제 수동 확인 전환` 한 줄을 남긴다 — 자동으로 다시 보내지 않는다(codex 4회차 6번). 로그에 빌링키를 남기지 않는다(`BillingPgHttpLog` 경로 템플릿).
- 수단마다 자기 빌키라 다른 수단이 같은 키를 가리키는지 보지 않는다(APP-1600).
- 사용자 명령(`DeleteBillingPaymentMethodService`, ADMIN): 구독이 없거나(FREE·ENDED) 해지 예약 중일 때만 ACTIVE 카드를 지운다. 살아 있는 구독(해지 예약 없는 ACTIVE)의 ACTIVE 카드는 409 `BILLING_METHOD_IN_USE`(새 오류 코드). 이 공간의 수단이 아니거나 없으면 404 `BILLING_PAYMENT_METHOD_NOT_FOUND`(2026-11-12, 등록·결제의 「남의 것은 404」와 맞춤 — 전에는 409 `BILLING_STATE_CHANGED`). 지운 뒤 재개는 수단이 없어 409 `BILLING_STATE_CHANGED`. 이미 지웠거나 지우는 중이면 무효과.

## 운영자 전액 환불 (OPERATOR, 2026-11-11 결정 · APP-1576 운영자 명령의 일부)

- 사용자 환불 명령·조건(`billing.refund.*`)·녹음 중 거절 가드·`BILLING_REFUND_NOT_ALLOWED`·`allowedActions` 의 `REQUEST_REFUND` 는 지웠다. 환불은 문의로 받고, 문의를 받은 운영자가 `RequestOperatorRefundService` 로 실행하는 것이 유일한 입구다. 조건 검사는 없다(사람이 판단했다).
- 입구 `POST /v1/billing/operator/payments/{paymentId}/refunds` 본문 `{reason, requestKey}`(사유 1~500자 필수) → 202 `{refundId, paymentId, amountKrw, origin, status}`. 기존 사용자 인증(쿠키 JWT) 위에 서비스 운영자(`operator.emails`, APP-1615)만 부르고, 아니면 이 서버에 없는 경로와 같은 404 `NOT_FOUND` 다. 운영자 여부는 본문을 읽기 전에 공통 인터셉터가 가른다 — 운영자가 아니면 본문이 비었거나 깨졌거나 검증에 걸려도 404 이고, 본문 검증(400)은 운영자에게만 돈다. 공간 멤버·ADMIN 일 필요는 없다. web 이 부르지 않아 DocsTest 를 두지 않으므로 OpenAPI·web 미러에 없다(동작은 `BillingOperatorControllerApiTest`). 잠금은 root `FOR UPDATE` 하나(결과 TX 와 같은 줄). 승인되지 않은(결과 불명 포함) 결제는 409 `BILLING_STATE_CHANGED`, 같은 구독에 미정산 시도가 있으면 409 `BILLING_IN_PROGRESS`, 같은 결제에 진행 중이거나 끝난 환불(효과 슬롯)이 있으면 새로 만들지 않고 그 환불을 돌려준다. 같은 requestKey 는 같은 환불, 같은 키·다른 본문은 409 `REQUEST_KEY_CONFLICT`(멱등 기록의 행위자는 운영자).
- PG 를 부르지 않고 OPERATOR 환불 PENDING(원 attempt·계약·scope·금액 고정, 새 멱등키, reasonCode `USER_REQUESTED`, `requested_by_user_id`=운영자, `reason_note`=사유 — `V20261112_2219`, PG 로 보내지 않는다)과 갱신 중단(`cancelAtPeriodEnd`, 환불이 거절돼도 유지. **대상이 지금 유료 cycle 의 결제일 때만** — 지난 기간 결제의 환불은 그 결제의 지급만 거두고 다음 갱신을 멈추지 않는다)을 한 TX 에 남긴다(취소 의도를 먼저 기록한 뒤 실행). 출처는 `OPERATOR` 다(2026-11-12 뜻과 반대이던 `USER` 에서 바꿈). 로그는 `결제 운영자 환불 접수 완료: userId=…, workspaceId=…, refundId=…, attemptId=…` 한 줄(사유 원문·카드·결제 키 없음). 실행·복구·결과는 COMPENSATION 과 같은 worker(`CancelRefundHandler`·`ApplyRefundResultHandler`)이고, 집행 목록과 상관없이 보낸다(이미 생긴 행을 처리하는 쪽은 목록을 보지 않는다).
- 성공 TX: refund SUCCEEDED·원 cycle REFUNDED·연결 PAID 지급 REVOKED·**current paid cycle 이 대상과 같고 root 가 ACTIVE 일 때만** root ENDED/REFUNDED. root 를 닫을 때 결과를 기다리는 갱신 cycle 이 열려 있으면 ABANDONED, 그 RENEWAL_PENDING 지급도 REVOKED 로 같은 TX 에서 닫는다 — 운영자 환불은 미정산 시도가 있으면 요청이 `BILLING_IN_PROGRESS` 로 먼저 막히지만 외부 전액 취소의 대사(`settleMoney`)는 결과 불명 갱신과 겹칠 수 있다. 갱신 거절로 이미 `ENDED/UNPAID` 인 구독의 이전 결제를 환불하면 지급만 거두고 종료 사유는 그대로다. **C02**: 늦게 온 결과는 이미 반영된 같은 사실이면 무효과라, 그 사이 새로 산 구독의 root·지급을 건드리지 않는다(`RequestOperatorRefundServiceIT`).

## 운영 절차 (APP-1576)

수동 확인이 선 결제는 그 공간의 새 구매·재개·카드 교체를 409 로 막고(해지 예약은 받는다) 감시 ERROR 를 매시간 울린다. 사람이 PG 관리 화면에서 확인한 뒤 아래 명령으로 끝낸다. **이 명령들은 PG 를 부르지 않는다.** web 이 부르지 않아 OpenAPI·web 미러에 없다(동작은 `BillingOperatorControllerApiTest`·`Resolve*ServiceIT`·`AcknowledgeBillingReviewServiceIT`).

- **운영자 계정**(APP-1615): 서비스 운영자 판정 하나를 쓴다 — 로그인 사용자의 `users.email` 이 `operator.emails`(환경변수 `OPERATOR_EMAILS`, 쉼표로 여럿, 기본 `team.minswon@gmail.com`)에 있으면 운영자다. 운영 배포는 기본값을 쓴다. 운영자는 평소 로그인 쿠키(`access_token`)로 부르고, 운영자가 아니면 모든 운영 경로가 본문·경로 값과 상관없이 없는 경로와 같은 404 `NOT_FOUND` 다. 규칙은 `docs/issues/APP-1615-operator-access/contract.md`. 옛 `billing.operator-user-ids`(`BILLING_OPERATOR_USER_IDS`)는 지웠다.
- **목록**: `GET /v1/billing/operator/reviews` → `reviews[]` 에 `kind`·`id`·`workspaceId`·`subscriptionId`·`orderId`·`amountKrw`·`status`·`reason`(오류 코드·격리 사유)·`createdAt`·`ageSeconds`. 빌링키·카드·이메일은 없다. 감시 건수와 같은 조건이다.
- **종류별로 PG 화면에서 볼 것과 명령** (본문은 모두 `reason`(1~500자)·`requestKey` 필수):

| kind | PG 화면에서 | 명령 |
|---|---|---|
| `ATTEMPT` | `orderId` 의 승인 여부·금액 | `POST /v1/billing/operator/attempts/{id}/resolution` `{outcome: APPROVED\|NOT_APPROVED, pgTransactionKey}` — APPROVED 는 PG 결제 키 필수. 결과 불명이면 결과 handler 로 반영(지급 또는 보상 환불 / 회차 닫힘·카드 삭제·갱신이면 ENDED/UNPAID·종료 알림). 이미 확정된 시도는 같은 결과(같은 결제 키)일 때만 수동 확인을 끝내고 다르면 409 |
| `REFUND` | 그 결제의 취소 여부 | `POST /v1/billing/operator/refunds/{id}/resolution` `{outcome: COMPLETED\|NOT_COMPLETED, pgTransactionKey}` — COMPLETED 는 PG 취소 거래 키 필수. NOT_COMPLETED 로 닫으면 운영자 환불을 다시 걸 수 있다 |
| `REMOTE_TRANSACTION`(격리 거래) | 그 거래가 우리 어느 결제인지·모순의 까닭 | `…/reviews/REMOTE_TRANSACTION/{id}/acknowledgement`. 이어진 시도에 수동 확인이 섰으면 그 시도는 위 `ATTEMPT` 명령으로 따로 끝낸다 |
| `KEY_DELETION`(키 삭제 수동 확인) | 그 빌링키가 지워졌는지(남았으면 PG 화면에서 지운다) | `…/reviews/KEY_DELETION/{id}/acknowledgement` |

「확인함」은 상태를 바꾸지 않고 감사 한 줄만 남기며, 그 줄이 있으면 목록과 감시 건수에서 빠진다. 같은 `requestKey` 재전송은 같은 응답·효과 한 번, 같은 키·다른 본문은 409 `REQUEST_KEY_CONFLICT`, 이미 끝난 대상에 다시 보내면 409 `BILLING_STATE_CHANGED` 다.

```bash
curl -s -b "access_token=<운영자 쿠키>" https://<api>/v1/billing/operator/reviews
curl -s -b "access_token=<운영자 쿠키>" -H 'Content-Type: application/json' \
  -d '{"outcome":"APPROVED","pgTransactionKey":"<PG 결제 키>","reason":"<문의 번호·확인 내용>","requestKey":"<새 UUID>"}' \
  https://<api>/v1/billing/operator/attempts/<attemptId>/resolution
```

- **사람이 말한 결과와 PG 사실이 다를 때**: 확정한 시도·환불은 조회 복구가 다시 집지 않는다. 그 뒤 거래 대사가 다른 사실을 보면 기존 모순 격리가 받는다 — NOT_APPROVED 로 닫은 시도가 실제로 승인돼 있으면 적용이 `APPROVED_AFTER_DECLINE` 으로 그 시도에 수동 확인을 다시 세우고(원격 행 `APPLY_CONTRADICTION`), 다른 결제 키로 승인을 확정했으면 분류가 키 어긋남으로 격리한다. NOT_COMPLETED 로 닫은 환불이 실제로 취소돼 있으면 대사가 RECONCILIATION 환불로 지급 회수까지 반영한다. 대사가 없는 PG 에서는 아무도 다시 보지 않는다.
- **감사 기록**: `billing_operator_actions`(추가 전용, `V20261112_2219`) — 운영자·시각·명령(`ATTEMPT_APPROVED` … `ACKNOWLEDGE`·`REQUEST_REFUND`)·대상·공간·구독·사유·PG 키·requestKey. 상태를 바꾸는 명령은 같은 TX 에서 쓴다(쓰기가 실패하면 상태도 그대로). 운영자 환불 접수도 한 줄 남긴다. 보는 법: `SELECT created_at, operator_user_id, action, target_kind, target_id, workspace_id, reason FROM billing_operator_actions ORDER BY created_at DESC LIMIT 50;`(운영 DB 는 ECS 일회성 태스크로 읽는다).

### 결과 불명·늦은 승인을 다루는 원칙 (2026-11-13)

아주 드문 예외는 자동화하지 않고 아래 기준과 절차로 둔다(구현 없음).

- **닫힌(FAILED) 결제에 늦은 승인이 발견되면** 지금처럼 격리한다(`APPROVED_AFTER_DECLINE`). 운영자가 나이스페이 관리자 화면에서 그 거래를 직접 취소한 뒤 격리를 「확인함」으로 처리한다. 자동 환불은 만들지 않는다.
- **결과를 모르는 갱신의 Pro 유지에는 상한을 두지 않는다.** 첫 전송 10분 뒤 경보가 가고 같은 건수는 한 시간마다 다시 울리므로 운영자가 확정한다.
- **운영자는 `U107`(`PG_NOT_FOUND`)만으로 NOT_APPROVED 를 확정하지 않는다.** 관리자 화면에서 확인한다. 운영자 APPROVED 확정이 승인 시각을 확정 시각으로 두는 한계는 그대로다.
- **수동 확인이 선 승인은 결제(첫 전송) 뒤 24시간 안에 운영자가 확정한다.** 고객 화면과 메일이 「늦어도 24시간 안에 알려 드립니다」라고 말한다. 대기 건이 있는 동안 감시가 `결제 이상 감지` ERROR 를 `billing.watch.repeat-every`(1시간)마다 다시 남기므로 기한을 넘기는 건은 그 경보로 드러난다. 기한이 지나도 서버가 스스로 닫지는 않는다(자동 종결과 갱신 결과 대기 지급의 상한은 사람이 기한 안에 보지 못하는 규모가 될 때 함께 넣는다 — 근거는 결제 폴더 `조사/V07` 5절).
- **보류한 것과 다시 볼 조건**: 같은 주문번호 자동 재전송은 나이스페이가 주문번호 중복 검사의 범위(처리 중 요청 포함 여부·날짜 범위)를 답하거나 운영 시험으로 확인될 때 다시 본다. 웹훅도 하지 않는다. 망취소는 첫 구매에만 쓴다(2026-11-14, 아래 절).

## 첫 구매 망취소 (2026-11-14, APP-1600 · 2026-11-19 60초·의도 기록, APP-1687)

나이스페이 주문 조회는 **실패한 승인을 보여 주지 않는다**(404 `U107`). 그래서 응답을 잃은 거절은 조회로 끝내 확정되지 않고, 전에는 모두 10분 뒤 수동 확인으로 사람이 닫았으며 그동안 첫 구매 고객은 다시 살 수 없었다. 첫 구매만 망취소로 닫는다(`ChargeAttemptHandler.recover`).

1. 승인 요청 → 응답 유실(읽기 시간 초과 30초 등) → UNKNOWN. 다시 보내지 않는다(그대로).
2. 조회: 결과 불명 직후 곧바로, 그 뒤 첫 전송 기준 5초 간격으로 망취소 시각까지(「없음」일 때), 그 뒤 3·6·10분, 10분 간격(「PG 포트」, APP-1687). 승인·거절이면 지금처럼 반영하고 끝. 없음·불명이면 UNKNOWN, 다음 조회.
3. **망취소 조건**(모두): 회차가 `PURCHASE` · 이번 조회가 「없다」는 답(NotFound — 불명이 아니다), 또는 망취소 의도가 남은 시도의 조회가 취소되지 않은 승인(아래 6번) · 첫 전송 뒤 `billing.net-cancel-after`(PT60S, 2026-11-14~19 는 PT90S) 이상 · `billing.net-cancel-window`(PT1H) 미만. 같은 복구 회차·같은 claim 에서 그 주문번호로 망취소를 부른다.
   - **의도 기록**(APP-1687): 망취소 HTTP **직전** 짧은 TX 에서 시도를 잠그고 지금 claim 세대·PROCESSING·창 안을 다시 본 뒤 `billing_payment_attempts.net_cancel_requested_at`(처음 시각을 남긴다, `V20261119_0315`)을 커밋한다. 세대가 다르면(다른 작업자가 가져감) 보내지 않고 INFO `결제 망취소 건너뜀: attemptId, reason=claim_superseded`. HTTP 도중 죽어도 의도는 남는다.
   - **응답 반영도 세대를 본다**: 망취소 뒤의 결과(없음 → 거절, 다시 조회의 취소된 승인, 불명)는 결과 TX 에서 지금 claim 세대·PROCESSING 일 때만 반영하고, 아니면 INFO `결제 승인 결과 무시: attemptId, attempt, reason=claim_superseded` 로 버린다 — 가져간 작업자가 저장된 의도로 다시 조회·망취소한다(「잠금 순서」의 예외).

| 요청 | 답 | 처리 |
| --- | --- | --- |
| 조회 `findCharge` | 승인 / 거절 / 없음 / 불명 | 반영 / 반영 / 망취소 조건을 본다 / UNKNOWN |
| 망취소 `netCancel` | 없음(404 `U107`) | 확정 거절 `NET_CANCEL_NOT_FOUND`(기존 거절 길) — 시도 FAILED, 회차 닫힘, 다시 살 수 있음, UNKNOWN 을 거친 첫 구매라 「결제 미승인」 메일 하나, 제품 사건 `billing_payment_declined` `reason=not_found` |
| | 취소함(200 `0000` `cancelled`) · 이미 취소(200 `2015`) | 답으로 닫지 않고 곧바로 **다시 조회**한다. 조회의 취소된 승인(`canceled=true`)이 결과다 → 권한·결제 완료 메일 없이 보상 환불(`CANCELED_AT_PG`)이 PG 의 취소를 조회로 확정해 SUCCEEDED, 환불 완료 메일(자동 취소). 다시 조회에 아직 안 보이면 UNKNOWN 으로 두고 다음 회차 |
| | 불명(시간 초과·5xx·`2020` 유효 시간 초과·해석 불가) | UNKNOWN. 창 안이면 다음 회차가 조회 → 망취소를 되풀이한다 |
| 다시 조회 `findCharge` | 취소된 승인 / 그 밖 | 보상 환불 길 / UNKNOWN |

4. 창(1시간)이 지나면 망취소하지 않고 자동 조회도 멈춘다(「PG 포트」의 「자동 처리는 첫 전송 뒤 1시간까지만」). 수동 확인(`unknown-alert-after` 10분, 운영자 확정)은 그대로다 — 10분에 선 수동 확인은 그 뒤 망취소가 닫으면 확정 사실로 내려간다.
5. 갱신은 망취소하지 않는다 — 망취소가 성공하면 정상 결제가 취소되고 구독이 끝나는데, 다시 청구하는 길이 따로 필요하다. 갱신은 같은 주문번호 1회 재전송으로 닫는다(「갱신」).
6. **망취소 의도가 있는 시도의 승인은 권한을 주지 않는다**(APP-1687): 조회·거래 대사·운영자 확정 어느 길로 승인이 와도 결과 TX 가 보상 환불(사유 `NET_CANCEL_REQUESTED`, 「보상 환불」)로 보낸다. 의도 커밋 직후 HTTP 전에 죽었거나 취소 응답만 잃은 경우가 여기 걸린다. 복구 조회가 의도 있는 시도에서 취소되지 않은 승인(`paid`)을 보면 창 안이면 망취소를 다시 보내고(세대 확인), 창 밖이면 승인으로 반영해 이 규칙으로 보상 환불한다. 조회가 부분 취소(`partialCancelled`, 어댑터의 `ChargeApproved.partiallyCanceled`)면 망취소·지급·환불 없이 수동 확인(`PARTIALLY_CANCELED`)으로 격리한다 — 전액 취소인 보상 환불이 맞지 않는다. 의도 있는 시도의 망취소 「없음」은 조회가 「없음」이었을 때만 거절로 닫고, 조회가 승인이었으면 UNKNOWN 으로 두고 다음 회차가 다시 본다.

**값과 근거**: 읽기 시간 초과 30초는 나이스페이 문서(`common_preparations.md` 「타임아웃 정보」)다. 여기에 조회 30초를 더한 60초(「타임아웃 30초 + 조회 30초」, 2026-11-19 결정)는 우리 판단이다 — 그 사이 5초 간격 조회가 처리 중이던 승인을 먼저 찾고, 조회 일정이 망취소 시각을 반드시 한 번 본다(APP-1687). 1시간은 나이스페이 망취소의 유효 시간이다(넘으면 `2020`).

**`U107` 의 뜻**: 「지금 승인된 것이 없다」이고 **뒤의 승인을 막지 않는다**(샌드박스 2026-11-13·14, 겹쳐 보낸 경우 포함 — 「없음」 뒤 같은 주문번호의 승인이 다시 됐다). 그래서 남는 위험이 있다: **「없음」으로 닫은 뒤 PG 에 승인이 나타나는 경우**. 거래 대사가 그 승인을 닫힌 시도의 늦은 승인으로 격리하고(`APPROVED_AFTER_DECLINE`, 수동 확인), 운영자는 나이스페이 관리자 화면에서 그 거래를 취소한 뒤 대사 행을 「확인함」으로 처리한다(「결과 불명·늦은 승인을 다루는 원칙」과 같다).

로그: 망취소마다 INFO `결제 망취소 응답 완료: attemptId, orderId, result`(`NotFound`·`Canceled`·`AlreadyCanceled`·`Unknown`), 조회가 「없음」이었는데 취소함·이미 취소면 WARN `결제 망취소 승인 발견: attemptId, orderId, result`(조회가 승인을 놓쳤다는 뜻). 지표 `billing.net_cancel.results{outcome}`(「지표와 알림용 로그」). PG 코드·빌링키는 싣지 않는다. 어댑터 경계 줄 `나이스페이 응답 분류 완료: op=netCancel, …` 이 HTTP 상태·`resultCode` 를 남긴다. 망취소가 없는 PG(포트 기본 구현 null)는 3번을 건너뛴다.

시험: `ChargeAttemptHandlerIT`(60초 전 미호출·30초 직후 승인·없음·취소함·이미 취소·불명과 창·바깥 취소·의도 전 세대 변경 미전송·응답 중 세대 변경 무시·의도 뒤 승인의 창 안 재망취소와 창 밖 보상 환불·부분 취소 격리), `ResolveChargeAttemptServiceIT`·`ApplyRemoteTransactionsHandlerIT`(의도 있는 시도의 운영자·대사 승인 → 보상 환불), `RunBillingRenewalTickServiceIT`(갱신 미호출), `ClassifyRemoteTransactionsHandlerIT`(보상 환불로 닫은 승인·취소 행이 일치), `NicepayBillingProviderIT`·`FakePgBillingProviderIT`·`test_fake_pg.py`(어댑터), 하네스 N1(없음 → 닫힘 → 다시 구매).

## 기간

- anchor = 첫 승인 시각의 Asia/Seoul 일·시각. 기간은 `[start, end)`.
- n번째 기간의 시작 = 원 anchor 일을 그 달의 말일로 clamp 한 날짜의 anchor 시각(1/31 → 2/28(29) → 3/31).
- 갱신은 예정 기간을 미리 고정하고 늦게 성공해도 밀지 않는다.

## 갱신 (APP-1559)

- 갱신 tick(`RunBillingRenewalTickService`, 전용 풀 `billingRenewScheduler`, `billing.tick.renew-interval` 기본 1분)이 `ACTIVE` 이고 `current_period_end <= now` 인 root 를 찾는다. **PG 를 부르지 않는다** — root 마다 짧은 TX(`RenewSubscriptionHandler`, 잠금 root → cycle → attempt)에서 다음 기간 `RENEWAL` cycle(예정 기간 = `anchor.periodAfter(current)`)과 PENDING 승인 시도 A1 을 만들고, 승인은 실행 tick 이 한다. 집행 목록도 결제 root 행도 없으면 tick 마다 존재 확인 한 번(`BillingWorkerGate`)으로 끝난다.
- 주기당 cycle 하나: root 잠금 뒤 OPEN cycle 이 있으면 아무것도 하지 않고, `uq_billing_cycles_renewal_period (subscription_id, scheduled_period_start)` 가 받친다. 두 작업자가 같은 root 에 줄 서도 cycle·시도·승인·지급은 하나다(`RunBillingRenewalTickServiceIT`).
- 잠근 뒤 다시 본다: 기간이 아직 안 끝남이면 무효과(공간이 목록에서 빠졌어도 갱신한다 — 이미 시작한 구독이다). 해지 예약(`cancel_at_period_end`)·청구 중단(담당자 이탈·강등·공간 삭제가 세운 같은 플래그·`accept_new_grants=false`)이면 청구 없이 `ENDED/EXPIRED`. 상품 버전(`billing.plan.policy-version`)이 root 의 동의 버전과 다르면 새 동의 없이 청구하지 않고 `ENDED/EXPIRED`(WARN 아님, INFO `reason=policy_changed`). 미정산 거래가 있으면 다음 tick 에 다시 본다. ACTIVE 수단이 없거나 계약이 다르면 `ENDED/EXPIRED`(`reason=no_method`). 갱신을 연 뒤 청구가 중단돼 시도가 보내지지 않고 `CHARGE_HALTED` 로 닫혔으면(PG 거절이 아니라 미납 종료가 아니다) 그 cycle 의 시도가 모두 확정 실패(수동 확인 없음)일 때 cycle 을 `ABANDONED`, RENEWAL_PENDING 지급을 회수하고 해지 예약과 같은 `ENDED/EXPIRED`(`reason=canceled`)로 닫는다 — 고치기 전에는 ACTIVE 로 영구히 남았다(APP-1582). 후보 조회(`findRenewalDueIds`)는 이 중 무효과로 끝날 행(OPEN cycle 이 있음 — 위 청구 중단으로 닫을 것은 넣는다 —·끝낼 까닭 없이 미정산 대기)을 SQL 로 뺀다 — 앞 행이 상한을 채워 뒤 root 가 영영 안 잡히지 않게(codex 4회차 3번).
- **갱신 기한**(2026-11-14, V07 3절 1번): 갱신 회차가 아직 없고 기간 끝에서 `billing.renewal-overdue-after`(24시간) 넘게 지났으면 회차를 열지 않고 청구 없이 `ENDED/EXPIRED`(`reason=renewal_overdue`, WARN `결제 갱신 기한 초과 종료`)다 — 늦게 열면 Free 로 지낸 지나간 기간을 청구하고, 한 달 넘게 밀리면 달마다 잇달아 청구했다. 판정은 끝낼 까닭 바로 뒤·미정산 판정 앞이라 미정산이 남아 있어도 끝내고(남은 미정산은 복구·운영자가 끝낸다), 후보 조회도 이 행을 넣는다. 기한 안이면 지금처럼 다음 기간으로 열고, 열린 회차가 있는 구독은 무관하다(`RunBillingRenewalTickServiceIT`).
- 금액: 구매 등록은 `planSnapshotOf`(core `billing/application/BillingPlans.kt`) 한 곳에서 정한다(상품 단가 그대로 — 좌석 과금은 만들지 않기로 해 수량이 없다, APP-1582). **갱신은 설정을 다시 읽지 않고 root 의 지금 유료 cycle(직전에 결제한, 동의한 조건)의 plan snapshot 을 그대로 잇는다** — 금액 설정만 바꿔 기존 구독자에게 재동의 없이 새 금액을 청구하지 않는다. 가격을 바꾸려면 상품 버전을 올리고, 기존 구독은 위 `policy_changed` 로 다음 갱신 때 끝나 새로 동의한다(`RunBillingRenewalTickServiceIT`).
- **결과 대기 지급과 확정 거절**(APP-1623 「3일 미납 유예」, 2026-11-11 「거절되면 바로 종료」를 바꿈): 갱신을 열 때 같은 TX 에서 `RENEWAL_PENDING` 지급(출처 키 `RENEWAL_PENDING:{cycleId}`, 예정 기간, 무제한)을 남긴다. 이 지급은 **그 갱신 cycle 이 OPEN 인 동안만 유효**하다(유효 지급 조회 `findEffective` 가 `ends_at` 대신 cycle 상태를 본다) — 결과를 모르는(UNKNOWN·PROCESSING·수동 확인) 동안은 끝 시각과 상관없이 Pro 이고, 조회 복구가 확정하기를 기다린다. 모름을 거절로 닫지 않는다. 승인되면 PAID 가 먼저 읽히고(사용량·조회는 PAID → RENEWAL_PENDING → FREE 순) cycle 이 PAID 라 RENEWAL_PENDING 은 더 유효하지 않다. 갱신 승인이 **확정 거절**되면(응답·조회 복구·운영자 확인 `NOT_APPROVED`·`NO_ACTIVE_METHOD` 모두 `ApplyChargeResultHandler.closeDeclined` 한 곳) 그 결과 TX 에서 root `PAST_DUE`·`past_due_ends_at` = 지금 + `billing.past-due-grace`(기본 `P3D`)·빌링키 삭제 의도(거절된 카드 REVOKED)이고, **cycle 은 OPEN 으로 남아** RENEWAL_PENDING 이 유예 끝까지 Pro 를 잇는다. 같은 TX 에서 공간 ADMIN 마다 알림 `SUBSCRIPTION_PAYMENT_DECLINED`(필수, WEB + 메일 `PAYMENT_DECLINED`)를 낸다. **자동 재시도**(APP-1629): 어댑터가 다시 청구해 볼 만하다고 표시한 거절(`ChargeDeclined.retryable`, 나이스페이는 `3095` 카드사 실패 응답 — 한도 초과·잔액 부족 전용 코드가 없다)이고 청구 세대가 그대로이고 횟수(`billing.renewal-retries`)가 남았고 다음 시각(지금 + `billing.renewal-retry-interval`)이 유예 끝 전이면, 카드를 지우지 않고 root 에 `auto_retry_at`·`auto_retries` 만 남긴다. 시도는 미리 만들지 않는다(미리 만든 PENDING 은 미정산이라 카드 재등록·해지·유예 종료를 막는다) — 갱신 tick 이 그 시각에 root 를 잠근 채 다시 보고(열린 갱신 cycle·청구 중단 아님·수동 확인 없음·결과를 모르는 시도 없음·같은 계약의 ACTIVE 수단) 같은 cycle 에 새 시도를 만들거나 예약만 지운다. 조회·운영자 확인으로 확정된 거절(`PAYMENT_FAILED`·`NOT_APPROVED`)은 원래 코드를 몰라 재시도하지 않는다. 재시도가 다시 거절되면 같은 규칙으로 다음을 예약하고, 더 할 수 없으면 그때 카드를 지운다. 실행 tick 이 유예가 끝난 뒤에 깨면 보내지 않고 `PAST_DUE_EXPIRED` 로 닫는다. 해지 예약·청구 중단(`haltCharges` 가 예약도 지운다)이면 예약하지 않는다. 같은 회차의 다른 시도가 모순으로 수동 확인에 걸리면 예약을 지우고, 아직 안 보낸 시도는 전송 기록 TX 가 `CYCLE_UNDER_REVIEW` 로 닫는다(새 카드 청구도 같다). 재시도가 나가 있는 동안 새 카드가 발급돼 그 청구를 `slot_taken` 으로 건너뛰었으면, 그 재시도가 거절로 확정될 때 새 카드로 같은 cycle 을 이어 청구한다(이미 보낸 시도는 다시 보내지 않는다). 혼합 배포: 구버전 실행 작업자는 `PAST_DUE_EXPIRED`·`CYCLE_UNDER_REVIEW` 가드가 없다. 재시도는 유예 끝보다 하루 이상 앞서 만들어지고 롤링 배포 겹침은 몇 분이라 단계 배포를 두지 않았다. 구버전이 재시도 거절을 반영하면 카드를 지워 남은 재시도가 없어질 뿐이다(덜 청구하는 쪽). 롤백하면 `auto_retry_at` 은 읽히지 않고, 이미 만든 PENDING 재시도는 구버전이 같은 유예 안에서 보낸다. 알림·메일은 처음 미납이 될 때 한 번이고(payload `autoRetry`, 메일은 보낼 때 예약이 있으면 「등록된 카드로 다시 시도한다」 문장), 재시도마다 내지 않는다. 그 밖의 거절은 재청구 계기가 **미납 중 ADMIN 의 카드 등록(`CHANGE_CARD`, purpose `REPLACE`)** 하나다: 새 빌링키 발급 성공 결과 TX 가 새 수단을 ACTIVE(등록자가 새 결제자)로 두고 열린 갱신 cycle 에 새 시도를 만들어 커밋 뒤 실행 tick 을 깨운다. 승인되면 root `ACTIVE`, 기간은 원래 예정 기간 그대로다. 다시 확정 거절되면 그 카드만 REVOKED·삭제 의도이고 root `PAST_DUE`·끝 시각·알림은 그대로다(알림은 처음 미납이 될 때만). 결과 불명이면 기존 조회 복구다. 유예 끝은 갱신 tick 이 닫는다(아래 ④). 첫 구매 승인의 확정 거절은 그대로 회차의 끝이다 — 구매 cycle `ABANDONED`·빌링키 삭제 의도, 구독은 시작 전이라 FREE 그대로, 등록 상태는 `PAYMENT/DECLINED` + `START_PURCHASE`. 미납 중 카드 등록의 등록 상태는 재청구 시도를 따라 `PAYMENT/PROCESSING`·`UNKNOWN`, 다시 거절되면 `PAYMENT/DECLINED` + `CHANGE_CARD`, 승인되면 `COMPLETED` 다. (`V20261112_2219` 가 `RENEWAL_PENDING` 을, `V20261115_0020` 이 `PAST_DUE`·`past_due_ends_at` 을 CHECK 에 더함)
- **해지 예약·재개**(`CancelBillingSubscriptionService`·`ResumeBillingSubscriptionService`): PG 를 부르지 않는다. 잠금은 명령과 같다(workspace → ADMIN → root). 해지는 기간 안의 ACTIVE 와 **갱신 결과를 기다리는 ACTIVE**(기간이 끝나 RENEWAL 회차가 열려 있다, 2026-11-12 — 약관 초안 「언제든 해지」)를 받는다. 대기 중 해지의 뜻은 「지금 확인 중인 결제의 다음부터 청구하지 않는다」다 — 열린 갱신 시도는 그대로 가고(해지 예약은 청구 세대를 올리지 않아 아직 안 보낸 시도도 보낸다), 승인으로 확정되면 그 기간이 지급된 뒤 기간 끝에 청구 없이 `ENDED/EXPIRED`, 거절로 확정되면 다른 거절과 같이 미납 유예(`PAST_DUE`)이고 해지 예약 플래그는 남는다(유예 중 새 카드로 승인되면 그 기간 끝에 `ENDED/EXPIRED`, 그대로 두면 유예 끝에 `ENDED/UNPAID`). **미납 유예 중 해지**(APP-1623)는 예약이 아니라 그 자리 종료다 — 열린 갱신 cycle `ABANDONED`·RENEWAL_PENDING `REVOKED`·root `ENDED/EXPIRED`·빌링키 삭제 의도. 열린 갱신에 결과를 모르는 시도·수동 확인이 있으면 409 `BILLING_IN_PROGRESS`, 미납 중 재개는 409 `BILLING_STATE_CHANGED` 다. 기간이 끝났는데 갱신 회차가 아직 없으면(갱신 tick 전, 최대 `renew-interval`) 409 `BILLING_STATE_CHANGED`. 해지는 ADMIN 누구나, 기간 안에 진행 중·결과 불명(PENDING·PROCESSING·UNKNOWN) 승인·환불이 있으면 409 `BILLING_IN_PROGRESS` — **수동 확인만 걸려 있으면 해지 예약은 받는다**(다음 청구만 멈추고 PG 를 부르지 않는다, V01 1-6). 재개는 **ADMIN 누구나**(2026-11-11 결정) — 단 ACTIVE 수단이 있고 그 결제자가 아직 이 공간의 ADMIN 일 때만이고 새 권한 금지(공간 삭제)면 거절한다. 재개는 다음 청구를 되살리므로 미정산·수동 확인이 있으면 409 `BILLING_IN_PROGRESS` 다(구매·카드 교체와 같다). 수동 확인만 남았거나 갱신 결과를 기다리는 동안 `allowedActions` 는 `REFRESH_STATUS` 에 `CANCEL_SUBSCRIPTION`(해지 명령과 같은 조건, 이미 예약했으면 없음)만 더한다. 판정은 `Subscription.awaitingRenewal` 한 곳이다. 결제자가 나가거나 강등돼 청구가 멈춘 구독은 카드가 REVOKED 라 409 `BILLING_STATE_CHANGED` 이고 재개로 풀리지 않는다(`CancelBillingSubscriptionServiceIT`). `allowedActions` 의 `RESUME_SUBSCRIPTION` 도 같은 조건이다. **C01**: 같은 requestKey 재전송은 다시 적용하지 않고 지금 상태를 돌려주며, 새 키라도 `expectedVersion` 이 지금 root version 과 다르면 409. 해지 예약 플래그는 청구 중단(`haltCharges`)과 같은 `cancel_at_period_end` 이다.
- 결과 TX(`ApplyChargeResultHandler`): RENEWAL 은 예정 기간 그대로 cycle PAID·root `renew`·PAID 지급. 지급하지 못하는 경우(금액 불일치 외) 보상 환불 — 청구 중단·cycle 닫힘에 더해 `period_moved`(root 가 ACTIVE 가 아니거나 지금 기간이 예정 기간 바로 앞이 아님).

## 집행 범위와 fixture

- `billing.enforced-workspace-ids` 는 **새로 시작할 수 있는가**만 가른다. 세 상태가 겹치지 않는다 — 빈 값 = 결제 기능 꺼짐 / 공간 id 목록 = 그 공간만 / `*` 하나 = 모든 공간(구독이 없는 공간은 Free 월 한도, ADMIN 은 구매 가능. `*` 와 id 를 섞으면 기동 때 거절, 2026-11-11). 목록 판정은 `BillingProperties.enforces` 이고, **「판매 가능」은 `BillingProviderRegistry.sellable` 한 곳이다 = 집행 대상 && 기본 공급자(`billing.default-provider`) 어댑터가 계약 범위(`merchantScope`)를 선언했다**(2026-11-12). 구매 시작(`requireEnforced`)·요금제 조회의 `START_PURCHASE`·사용량 조회의 `enforced`·녹음 시작의 사용량 대상(`prepare`, Free 한도)이 모두 이것을 본다 — 목록만 켜고 어댑터가 없으면 구매 버튼도 한도도 없다(결정: 결제가 열리기 전에는 한도로 막지 않는다). **목록이 가르는 것은 새 구매 시작 하나다**(2026-11-12) — 밖의 공간은 등록 생성 purpose=PURCHASE 가 403 `BILLING_NOT_AVAILABLE` 이고 조회에 `START_PURCHASE` 가 없으며, 새 녹음은 사용량 행을 만들지 않는다. 해지 예약·재개·카드 변경(REPLACE)·등록 완료와 취소·카드 삭제·결제 내역 조회(공간·내)는 목록과 무관하게 받는다(대상 행이 없으면 각자의 상태 오류). 요금제 조회는 구매를 시작한 적이 있는(계약이 붙은 root) 공간이면 목록 밖이어도 전체를 준다(`enforced` = 「결제 화면을 보여 주는가」 = 집행 대상이거나 계약이 붙은 root 가 있다). 이미 있는 구독·시도·환불은 목록에서 빼도 끝까지 처리한다 — 유료 공간을 목록에서 빼서 청구를 멈추는 길은 없다(청구를 멈추는 것은 해지·청구 중단이다). worker 는 목록이 비어도 결제 root 행이 있으면 돌고, 목록도 결제 root 행도 없으면 tick 마다 존재 확인 한 번(`BillingWorkerGate`)으로 끝난다. 기본값은 빈 목록이라 운영에서 아무 공간도 바뀌지 않는다.
- 상품 fixture(시험 fixture, 판매 정책 아님): **Free**(코드 `FREE`) 1,200분(20시간)/달력월(Asia/Seoul)·인원 제한 없음(제품 결정, APP-1559), **Pro**(코드 `PRO`, 상품 버전 `TEST_MONTHLY_V1`) 24,900 KRW/월·**녹음 무제한**(지급·plan snapshot 의 제공량 null). 동의 버전 `BILLING_TEST_V1`. **운영 이름은 prod 문서가 덮는다**(2026-11-12): 상품명(`billing.plan.order-name`, 나이스페이 `goodsName` 으로 카드 영수증에 찍힘) `HeyMoa Pro 월 구독`·상품 버전 `PRO_MONTHLY_V1`·동의 버전 `BILLING_V1`. 기본값은 시험·fixture 가 문자열로 박아 두어 그대로 둔다. 첫 판매 뒤 상품 버전을 바꾸면 기존 구독이 다음 갱신일에 `policy_changed` 로 끝나므로 판매 전에 정한 값이다. 등록 요청의 `expectedProductVersion` 은 상품 코드가 아니라 상품 버전(`product.policyVersion`)과 비교한다.
- 응답의 제공량(`product.recordingAllowanceMinutes`·`entitlement.recordingAllowanceMinutes`·setup 응답의 같은 필드)은 null 이면 무제한. 비교표용으로 `product.freeRecordingAllowanceMinutes`(Free 제공량)를 함께 싣고, 지금 플랜은 `entitlement.planCode`(FREE|PRO)다. 등록 상태 응답(complete·cancel·`GET /v1/me/billing/setups/{setupId}`)에는 등록에 고정된 `provider`·`planCode` 를 싣는다(ACCESS_LOST 면 null).
- `testPaymentNotice`: contract 의 PG 어댑터가 선언한다(`BillingProviderPort.testPaymentNotice`, 모드로 추론하지 않는다 — 계약 전에는 기본 PG 어댑터가 선언한 scope 의 값). 값은 `SIMULATED_NO_CHARGE`(fake·나이스페이 샌드박스, 청구 없음) 하나이고 null 은 안내 없음(실결제). 서버가 정하고 setup 에 snapshot.
- 신규 contract 의 provider 는 `billing.default-provider`(기본 FAKE, **prod 문서는 NICEPAY** — 운영에서 fake 어댑터는 기동이 막힌다) 로 서버가 정하고, **scope(mode·merchantId)는 그 provider 어댑터가 선언한 `BillingProviderPort.merchantScope`** 에서 온다. 어댑터가 없거나 null 이면 구매 시작이 `BILLING_NOT_AVAILABLE`. 공통 `billing.merchant-id` 는 없앴다(codex 2회차 10번). 브라우저는 provider 를 고르지 않는다.

## fake PG (1단계)

- 앱 DB 와 독립된 프로세스의 HTTP fake(`fake-pg/fake_pg.py`, APP-1557)와 그에 붙는 어댑터 `FakePgBillingProvider`. 장부(주문번호별 효과, HTTP 요청 수)는 fake 가 가진다.
- **나이스페이처럼 군다**(APP-1600): 멱등키가 없고, 같은 주문번호의 두 번째 승인은 409 `DUPLICATED_ORDER_ID` 로 답하며 원 결과를 주지 않는다(어댑터는 Unknown). 조회 `GET /v1/payments/orders/{orderId}?payDate=YYYYMMDD` 는 결제일자(승인 시각의 KST 날짜)가 맞아야 찾는다. 취소 `POST /v1/payments/orders/{orderId}/cancel {payDate, cancelAmount}` 는 전액만이고, 이미 취소된 주문과 없는 주문이 같은 409 `CANCEL_UNAVAILABLE` 이다. 망취소 `POST /v1/payments/netcancel {orderId}`(2026-11-14)는 날짜 없이 주문번호로 찾아 승인돼 있으면 전액 취소(200 `CANCELED`), 이미 취소면 409 `ALREADY_CANCELED_PAYMENT`, 승인된 적 없으면 404 `NOT_FOUND_PAYMENT` 다(장애 주입 op `netcancel`). 조회의 `CANCELED` 는 어댑터가 `canceled=true` 를 단다. 어댑터는 연결 수립 실패(`ConnectException`)만 `NotSent` 로 가르고 연결 시간 초과는 Unknown 이다. 카드 등록은 서버가 `POST /v1/billing/issue {orderId, cardNo, expYear, expMonth, idNo, cardPw}` 를 부르고 **발급마다 새 빌링키**를 받는다(평문 JSON — 시험 서버라 `encData` 를 흉내 내지 않는다, 장부에는 끝 4자리만). 시험 카드번호 `4000000000000002` 는 발급 거절(403 `REJECT_CARD_PAYMENT`), `…0069` 는 승인 거절 카드, `…0077` 은 승인 응답 없음 카드다. 발급 응답 유실은 장애 `{op: issue, match: {orderId}, mode: DROP_RESPONSE_AFTER_EFFECT}`. 승인은 customerKey 를 대조하지 않는다(서버도 보내지 않는다 — 토스·페이플 시절의 고객 키 열은 APP-1582 에서 지웠다). 거래 목록 `GET /v1/transactions?date=YYYYMMDD[&lastKey=]` 은 날짜(KST) 하나의 거래를 최신순으로 한 쪽씩 주고 `hasMore`·`lastKey` 로 다음 쪽을 넘긴다(쪽 크기 `--list-page-size`, 「목록을 읽는 도중 실패」는 장애 match `continued`). `billing.fake.enabled=true` 일 때만 어댑터 빈이 생긴다. `prod` 프로필에서 켜면 조용히 무시하지 않고 기동이 실패한다(어댑터 생성자의 `require`, `FakePgBillingProviderIT`).
- **운영자 환불 전 확인**(V03 G4): 문의 본문의 결제 번호는 누구나 적을 수 있다. 환불하기 전에 **문의한 사용자가 그 결제의 결제자이거나 그 공간의 지금 ADMIN 인지** 대조한다. 아래가 0행이면 환불하지 않고, 그 공간의 ADMIN 에게서 다시 문의를 받는다. 환불 사유(`reason`)에는 문의 번호를 적는다(예: `문의 #<feedbackId>: 결제 직후 해지 요청`).
  `SELECT a.id FROM billing_payment_attempts a JOIN billing_payment_methods m ON m.id = a.payment_method_id JOIN billing_subscriptions s ON s.id = a.subscription_id JOIN feedbacks f ON f.id = '<feedbackId>' WHERE a.id = '<paymentId>' AND (m.payer_user_id = f.user_id OR EXISTS (SELECT 1 FROM workspace_members w WHERE w.workspace_id = s.workspace_id AND w.user_id = f.user_id AND w.role = 'ADMIN'));`(운영 DB 는 ECS 일회성 태스크로 읽는다)
- **운영자 환불 전 조건 확인**(2026-11-12 결정 「운영자가 판단」): 약관 제13조의 조건은 **결제일부터 7일 이내에 요청하고, 요청한 때까지 그 결제 기간의 워크스페이스 전체 녹음 합계가 20시간 이하**이면 전액 환불이다. 첫 결제와 매월 갱신 결제에 각각 적용한다. 환불 명령은 이 조건을 검사하지 않는다. 운영자가 아래 값을 보고 정하고, 조건 밖인데 환불하면 사유(`reason`)에 그렇게 적는다. 0행이면 승인된 결제가 아니다.
  - **7일**은 승인된 날의 다음 날부터 세어 대한민국 시간으로 7일째 되는 날이 끝날 때까지다. `now() - approved_at`(경과 시간)으로 보지 않고 아래의 `refund_deadline`(승인일 KST + 8일 0시)과 문의 접수 시각(`feedbacks.created_at`)을 견준다.
  - **녹음 합계**는 사용량 조회(`sumUsedSamplesOfPaidPeriod`)와 같은 기준이다 — 그 결제의 PAID 권한과 기간이 같은 PAID·RENEWAL_PENDING 권한의 사용량을 더한다(16,000 샘플 = 1초). 끝난 녹음만 들어 있고 **조회하는 때까지의 값이라 문의 뒤에 끝난 녹음도 들어간다.** 그래서 문의를 받은 즉시 조회하고 `used_hours` 와 조회 시각을 환불 사유(`reason`)에 적는다(예: `문의 #<feedbackId>: used_hours=3.20 (2026-11-13 14:05 KST 조회)`).
  - 늦게 조회해 20시간을 넘었으면 문의 접수 시각 뒤에 끝난 녹음을 빼고 다시 센다(두 번째 SQL). 녹음의 끝 시각은 전사 세션의 `ended_at` 이고, 노트가 지워져 세션이 없으면 사용 기록의 마지막 정산 시각(`billing_usage_sessions.updated_at`)으로 본다. 문의 시각에 아직 진행 중이던 녹음은 빠진다.
  - 결과는 요청을 받은 날부터 **3영업일 이내**에 알리고, 환불하면 그 안에 취소(환불 명령)를 요청한다.
  `SELECT a.approved_at, ((a.approved_at AT TIME ZONE 'Asia/Seoul')::date + 8)::timestamp AT TIME ZONE 'Asia/Seoul' AS refund_deadline, round(coalesce(sum(p.used_samples), 0) / 16000.0 / 3600, 2) AS used_hours FROM billing_payment_attempts a JOIN billing_entitlement_grants paid ON paid.source_payment_attempt_id = a.id AND paid.source_kind = 'PAID' JOIN billing_entitlement_grants g ON g.subscription_id = paid.subscription_id AND g.source_kind IN ('PAID', 'RENEWAL_PENDING') AND g.starts_at = paid.starts_at AND g.ends_at = paid.ends_at LEFT JOIN billing_usage_periods p ON p.grant_id = g.id WHERE a.id = '<paymentId>' GROUP BY a.id, a.approved_at;`
  `SELECT round(coalesce(sum(u.counted_samples), 0) / 16000.0 / 3600, 2) AS used_hours_at_inquiry FROM billing_payment_attempts a JOIN billing_entitlement_grants paid ON paid.source_payment_attempt_id = a.id AND paid.source_kind = 'PAID' JOIN billing_entitlement_grants g ON g.subscription_id = paid.subscription_id AND g.source_kind IN ('PAID', 'RENEWAL_PENDING') AND g.starts_at = paid.starts_at AND g.ends_at = paid.ends_at JOIN billing_usage_periods p ON p.grant_id = g.id JOIN billing_usage_sessions u ON u.usage_period_id = p.id LEFT JOIN transcription_sessions ts ON ts.id = u.session_id JOIN feedbacks f ON f.id = '<feedbackId>' WHERE a.id = '<paymentId>' AND coalesce(ts.ended_at, u.updated_at) <= f.created_at;`
- fake 서버의 상점(`--merchant 시크릿=MID`, 기본 `FAKE_MID_A`)은 시크릿으로 가르고, 앱 contract 의 상점은 어댑터 설정 `billing.fake.merchant-id`(기본 `heymoa-fake`)다. 두 이름은 서로 대조하지 않는다.

## REST (12번 문서 기준, 공통 envelope)

- `GET /v1/workspaces/{id}/billing` 요금제·구독·권한·allowedActions(멤버도 조회). 최신 시도의 상태 값(`latestAttemptStatus`)과 「팀이 처리 중」 사실(`teamSetupInProgress`)은 멤버에게도 나가고(화면이 「확인 중」·「팀의 구독 처리 중」을 보인다), 금액·카드·결제 id 가 든 청구 상세(`detail`)는 ADMIN 만이다. `closedReason`(REFUNDED|EXPIRED|UNPAID, `status=ENDED` 일 때만, 2026-11-11) — UNPAID 면 「결제가 승인되지 않아 구독이 종료되었습니다」. `pastDueEndsAt`(`status=PAST_DUE` 일 때만, APP-1623) — 미납 유예의 끝. 미납 중 ADMIN 의 `allowedActions` 는 `CHANGE_CARD`(카드를 다시 등록하면 바로 재청구)·`CANCEL_SUBSCRIPTION`(그 자리 종료)이고, 재청구 결과를 기다리는 동안은 `REFRESH_STATUS` 만이다. 권한(`entitlement`)은 열린 갱신 cycle 의 `RENEWAL_PENDING` 이다
- `POST /v1/workspaces/{id}/billing/setups`(201 새 등록 / 200 재전송·본인 진행 중, PG 를 부르지 않는다) · `POST .../setups/{setupId}/card`(200, 본문 `{cardNumber, expiryMonth(MM), expiryYear(YY), identity(생년월일 6자리|사업자등록번호 10자리), passwordPrefix(2자리)}`, 응답은 등록 조회와 같은 모양 — 「카드 등록」) · `POST .../setups/{setupId}/cancel`(CREATED 만, 시작한 등록은 409)
- `GET /v1/me/billing/setups/{setupId}` 원 등록자 전용 상태
- (지움, 2026-11-11) 확정 거절 뒤 재결제 `POST /v1/workspaces/{id}/billing/cycles/{cycleId}/attempts`. 거절은 그 회차를 닫고 카드를 지우며, 다시 쓰려면 새 등록으로 구매한다
- 등록 상태 값(`setupStatus`): `CREATED`·`ISSUING`·`ISSUED`·`ISSUE_REJECTED`·`ISSUE_UNKNOWN`·`CANCELED`·`EXPIRED`. 화면 단계(`stage`)·`status`: CREATED `CARD_AUTH_REQUIRED/WAITING`(`CONTINUE_SETUP`=카드 제출·`CANCEL_SETUP`), ISSUING `BILLING_KEY/PROCESSING`(다시 읽기), ISSUE_REJECTED `BILLING_KEY/DECLINED`·ISSUE_UNKNOWN `BILLING_KEY/UNKNOWN`(둘 다 `START_PURCHASE` — 새 등록부터), ISSUED 이후는 승인 단계(`PAYMENT`…). 공개(로그인 없는) 결제 경로는 없다
- 구독 관리(APP-1559, `BillingSubscriptionController`):
  - `POST /v1/workspaces/{id}/billing/subscription/cancel` · `…/resume` 본문 `{requestKey, expectedVersion}` → 200 `{subscriptionId, status, cancelAtPeriodEnd, currentPeriod, subscriptionVersion}`. 재개는 ADMIN 누구나(비ADMIN 403), 결제자가 ADMIN 이 아니게 됐으면 409
  - 카드 변경 시작: 기존 `POST …/billing/setups` 에 `purpose=REPLACE`(새 엔드포인트 없음)
  - (지움, 2026-11-11) 사용자 환불 `POST /v1/workspaces/{id}/billing/payments/{paymentId}/refunds`. 환불은 「운영자 전액 환불」의 운영자 입구로만 한다
  - `GET /v1/workspaces/{id}/billing/payments` 공간 결제 내역(ADMIN 누구나, 결제자가 아니어도) — 이 공간 root 의 시도만(PENDING 제외, 최신순 100). 비멤버 404 `WORKSPACE_NOT_FOUND`, 비ADMIN 403(공간 결제 상세와 같은 검사). 항목은 내 결제 내역의 항목에서 `maskedCard` 를 빼고 `payerName`(그 결제에 쓴 수단을 등록한 사용자의 이름, 탈퇴해 알 수 없으면 null)을 더한 것이다
  - `GET /v1/workspaces/{id}/billing/payments/{paymentId}` 공간 결제 상세(ADMIN). 비멤버 404 `WORKSPACE_NOT_FOUND`, 비ADMIN 403, 다른 공간 결제는 404 `BILLING_PAYMENT_NOT_FOUND`
  - 결제 항목(공간 결제 내역·공간 결제 상세·내 결제 내역)의 `receiptUrl`(nullable, APP-1600): PG 가 승인·조회 응답에 준 매출전표 주소. 어댑터가 `https://`·200자 이하만 싣고, 승인 응답이든 조회든 처음 받은 값을 `billing_payment_attempts.receipt_url`(`_1536` 에 더함) 에 남기며 덮지 않는다. 환불된 결제도 싣는다. 로그에 싣지 않는다
  - `GET /v1/me/billing/payments` 내 결제 내역 — 내가 결제자인 수단의 시도만(PENDING 제외, 최신순 100). 멤버십을 보지 않아 나간·지운 공간의 내 결제도 남고(공간 이름 스냅샷) 남의 결제는 같은 공간이어도 안 보인다
  - `DELETE /v1/workspaces/{id}/billing/payment-methods/{methodId}` → 204. 살아 있는 구독의 카드는 409 `BILLING_METHOD_IN_USE`, 이 공간의 카드가 아니면 404 `BILLING_PAYMENT_METHOD_NOT_FOUND`
  - 요금제 조회 `allowedActions` 에 `CANCEL_SUBSCRIPTION`·`RESUME_SUBSCRIPTION`·`CHANGE_CARD`·`DELETE_PAYMENT_METHOD`, ADMIN `detail` 에 `currentPaymentId`·`methodId`·`nextChargeAmountKrw`(다음 갱신이 실제로 청구할 금액 — 갱신 처리기와 같은 출처 `agreedPlanOf`·`renewalEndReason`(`BillingPlans.kt`)를 읽어 직전에 결제한 회차의 동의 금액이고 지금 설정의 `product.amountKrw` 와 다를 수 있다. 다음 결제가 없으면(Free·해지 예약·청구 중단·상품 버전 변경·종료) null)
  - 새 오류 코드(`BILLING_REFUND_NOT_ALLOWED` 는 2026-11-11 지움): `BILLING_METHOD_IN_USE`(409)·`BILLING_PAYMENT_NOT_FOUND`(404)·`BILLING_PAYMENT_METHOD_NOT_FOUND`(404). 새 노출 enum 값: `SubscriptionStatus.PAST_DUE`(APP-1623 미납 유예로 다시 넣음), `NotificationType`·`NotificationKind` 의 `SUBSCRIPTION_PAYMENT_DECLINED`(APP-1623), `GrantSourceKind.RENEWAL_PENDING`, `BillingAction` 넷(`REQUEST_REFUND` 는 지움), `CycleKind`·`CycleStatus`(결제 상세), `SubscriptionClosedReason`(요금제 조회 `closedReason`, 2026-11-11). 도달할 수 없던 `BillingAction.RETRY_PAYMENT`·`GrantSourceKind.LEGACY_ACCESS`·`TEST`·`BillingProvider.TOSS` 는 2026-11-12 지웠다(배포 전이라 계약에서 뺐다). `RefundOrigin.USER` 는 `OPERATOR`, `GrantSourceKind.GRACE` 는 `RENEWAL_PENDING` 으로 바꿨다
- 명령은 `requestKey` 를 받는다. 같은 키·같은 본문은 같은 결과, 같은 키·다른 본문은 409 `REQUEST_KEY_CONFLICT`, 확인한 상태가 바뀌었으면 409 `BILLING_STATE_CHANGED`.
- 카드 제출의 업무 키는 setupId 자체다 — 등록 하나에 발급은 한 번이고 첫 승인도 하나다.

## worker

- `BillingTickScheduler`(api, `@Scheduled`, 전용 풀): ① 실행 tick — 예정 시각이 된 PENDING attempt·PENDING refund 를 claim 해서 실행(카드 발급은 카드 제출 요청이 한다) ② 복구 tick(30초) — lease 가 지난 PROCESSING·UNKNOWN refund 를 claim 해서 조회하고, 끝에서 빌링키를 지우고 만료된 CREATED setup 과 리스가 지난 ISSUING setup 을 닫는다(`ExpireBillingSetupsHandler`, 전용 tick 없음). 승인 시도는 집지 않는다(APP-1687) ⑥ 결제 승인 복구 tick(APP-1687, `RecoverBillingChargeTickService`, `billingChargeRecoverScheduler` 풀 1, `billing.tick.charge-recover-interval` 5초) — 회수 조건은 전과 같다(PROCESSING 은 `lease_until` 만료, UNKNOWN 은 `next_attempt_at` 도래). tick 한 번에 최대 `billing.claim-batch-size` 건이고 **한 건씩** claim 한다(건마다 임대를 새로 건다 — 조회 한 번이 세 날짜를 차례로 부르므로 묶음으로 집으면 뒤 건의 임대가 처리 전에 지날 수 있다). 전송 기록이 없는 만료 PROCESSING 은 지금처럼 최초 전송(`charge`)을 한다. 두 tick 이 같은 시도를 집지 않는다 ⑤ 감시 tick(2026-11-13, `billingWatchScheduler` 풀 1, `billing.tick.watch-interval` 30초) — 결제 이상 감시(아래)를 복구 tick 과 따로 돌린다. 복구가 PG·DB 를 기다리며 멈춰도 수동 확인과 ERROR 가 제때 선다.
- ④ 갱신 tick(APP-1559, `billingRenewScheduler`, `billing.tick.renew-interval` 1분) — 기간이 끝난 ACTIVE root 의 갱신 cycle·시도를 열고, 해지 예약·청구 중단이면 ENDED. 유예 안에서 `auto_retry_at` 이 된 PAST_DUE root 는 자동 재시도 시도를 만들거나 예약을 지운다(APP-1629). 미납 유예가 끝난 PAST_DUE root 는 열린 갱신 cycle 의 시도가 모두 확정 실패(수동 확인 없음)일 때 cycle `ABANDONED`·RENEWAL_PENDING `REVOKED`·`ENDED/UNPAID`·빌링키 삭제 의도로 닫고 ADMIN 마다 `SUBSCRIPTION_ENDED_UNPAID` 를 낸다(APP-1623). PENDING·PROCESSING·UNKNOWN·수동 확인 시도가 있으면 닫지 않고 기다린다. 집행 목록도 결제 root 행도 없으면 tick 마다 존재 확인 한 번(`BillingWorkerGate`)으로 끝난다. 빌링키 삭제는 복구 tick 이 이어서 한다.
- 실행·복구·갱신·수집·분류·적용 tick 은 진입에서 `BillingWorkerGate` 를 본다 — 집행 목록이 비어 있지 않거나 결제 root 행이 하나라도 있으면 돌고, 한 번 열리면 그 프로세스가 사는 동안 다시 묻지 않는다. 목록도 행도 없으면(운영 기본값) tick 마다 존재 확인 쿼리 한 번이다(2026-11-12 「SQL 0」에서 바꿈 — 목록을 비우면 이미 보낸 승인의 조회 복구·보상 환불·빌링키 삭제까지 멈췄다). 이것이 worker 가 목록을 보는 유일한 자리다. 공간별 판정은 worker 에 없다 — claim 조회·전송 직전 검사·결과 반영·보상 환불은 집행 여부를 보지 않는다(APP-1582).
- **결제 이상 감시(APP-1575 일부, `WatchBillingHandler`)**: 감시 tick 에서 먼저 첫 전송 뒤 `unknown-alert-after` 를 넘긴 미확정 승인에 수동 확인을 세우고(위 「PG 포트」), 집계 SQL 한 번(`BillingWatchRepositoryImpl`)으로 ① 밀린 일 — 예정 시각·리스가 `billing.watch.stale-after`(15분) 넘게 지난 PENDING·PROCESSING·UNKNOWN 승인·환불과 리스가 지난 발급 중(ISSUING) 등록, 전송 기록(`first_dispatched_at`) 없이 PROCESSING 인데 예정 시각이 `stale-after` 넘게 지난 승인(2026-11-14 V07 3절 2번 — 보낼 준비가 계속 실패하면 복구가 리스마다 다시 집어 리스로는 안 보인다. 집기·되돌림은 예정 시각을 바꾸지 않는다), 대사 적체(2026-11-13) — **생성 시각**이 `stale-after` 넘게 지난 RECEIVED·PENDING_APPLY 와 리스가 지난 APPLYING 원격 거래(재시도마다 바뀌는 갱신 시각으로 재면 적체가 숨는다, `stalledRemoteTransactionCount`) ② 수동 확인 대기 — 수동 확인 승인·환불, QUARANTINED 원격 거래, `key_deletion_manual_review` 수단 ③ 불변식 감사 — SUCCEEDED 승인인데 지급·효과 슬롯 환불·수동 확인이 모두 없음, PAID cycle 인데 SUCCEEDED 승인 없음, ACTIVE 구독인데 `[now − stale-after, now]` 와 겹치는 PAID 지급도, 갱신 cycle 이 열린 RENEWAL_PENDING 지급도 없음(기간 끝과 갱신 tick 사이를 오탐하지 않게), 환불 SUCCEEDED 인데 그 승인의 지급이 ACTIVE ④ 최근 `billing.watch.policy-ended-within`(24시간) 안에 기간 끝으로 끝났는데 상품 버전이 지금 설정과 다른 구독(`reason=policy_changed` 의 근사 — 종료 사유 세부를 저장하지 않아 `updated_at`·`policy_version` 으로 센다)을 센다. 하나라도 0 이 아니면 ERROR `결제 이상 감지: …Count=…` 한 줄(건수만, 식별자·금액·카드·빌링키 없음)을 남겨 기존 알림 규칙 `heymoa error logs` 가 받는다. 같은 건수는 인스턴스마다 `billing.watch.repeat-every`(1시간)에 한 번, 건수가 바뀌면 바로, 모두 0 이 되면 기억을 지운다. 지표·대시보드·새 채널은 없다. 대상 행은 운영자 목록(`GET /v1/billing/operator/reviews`, 아래 「운영 절차」)이 같은 질의로 보여 준다 — 수동 확인 넷의 조건은 `BillingWatchRepositoryImpl.REVIEWS` 한 곳이다. 끝내는 명령은 「운영 절차」(APP-1576).
- **첫 구매 깨우기**(2026-11-13): 카드 제출의 결과 TX 가 첫 승인 A1 을 PENDING 으로 만들었을 때만, 그 TX 가 커밋된 뒤(`afterCommit`) 포트 `BillingExecuteWakePort` 로 실행 tick 을 한 번 깨운다 — 5초 간격을 기다리지 않는다. 어댑터는 `BillingTickScheduler` 이고 `RunBillingTickService` 를 실행 tick 과 **같은 전용 풀**(`billingExecuteScheduler`, 크기 1)에 얹는다. 그래서 깨우기와 정해진 tick 은 한 스레드에서 차례로 돌고 같은 JVM 에서 겹치지 않는다(다른 인스턴스와는 지금처럼 SKIP LOCKED + 리스로 가른다). 새로 보내는 길이 아니라 같은 tick 을 한 번 더 부르는 것이고, 얹혀서 아직 안 돈 깨우기가 있으면 또 얹지 않는다. 요청 스레드는 얹기만 하고 기다리지 않으며, 얹기·실행이 실패해도 요청은 성공이고 WARN `결제 실행 깨우기 실패|거절: exception=…` 만 남긴다 — 놓친 시도는 다음 tick 이 보낸다(tick 이 정본). 카드 변경·발급 거절·발급 결과 불명·늦은 결과(첫 승인을 만들지 않음)는 깨우지 않는다. 깨우기는 tick 하트비트(`billing.tick.runs`)에 세지 않는다. 설정 값은 없다. 시험 컨텍스트는 이 포트를 대역(`RecordedBillingWakes`)으로 갈아 끼운다 — 실제 어댑터는 시험이 직접 부르는 tick 과 겨룬다.
- polling·카드 재제출은 승인 실행을 트리거하지 않는다. test profile 은 `@EnableScheduling` 이 꺼져 있으므로 테스트는 tick Service 를 직접 부르고, 실제 배선은 `local-run.md` 스모크와 `harness/` 실행 증거로 확인한다.

## 사용량 (APP-1562 1차)

- 센 길이: 봉인값(`transcription_sessions.audio_samples`, 봉인 때 `AudioObject.measure` 가 계산)과 저장된 오디오 행을 같은 계산으로 다시 잰 값 중 큰 쪽(아래 「닫힘」). 봉인값이 없으면 다시 잰 값이다. 단위는 16kHz 샘플 수(BIGINT)이고 분 올림이 없다. 분은 조회 응답에서만 내림으로 환산한다.
- 집행 대상(`billing.enforced-workspace-ids`)이 아닌 공간에서 **시작한** 녹음은 행을 만들지 않고 녹음 동작이 바뀌지 않는다(시작 때 root·지급·잔고도 안 만든다). 정산·닫힘·삭제는 목록을 보지 않고 사용 기록 행이 있는 세션만 센다. 그러나 **SQL 이 0 인 것은 목록이 비었을 때뿐이다** (codex 2회차 8번·3회차 7번):
  - 집행 목록이 비면(운영 기본) 녹음 경로(시작·봉인·닫힘·삭제)에 billing SQL 이 없다(`settle`·`usagePeriodIdOf` 가 저장소 전에 반환).
  - 목록이 비어 있지 않으면 비대상 공간도 봉인·닫힘은 세션당 `billing_usage_sessions` 인덱스 조회 1개, 노트 삭제는 그 노트의 세션 목록 조회 1개 + 세션당 인덱스 조회 1개를 한다(세션만으로는 공간을 몰라서). 행이 없으면 거기서 끝나고 오디오는 읽지 않는다.
  - 멤버 이탈·ADMIN 강등·공간 삭제 이벤트(`HaltBillingOnResponsibleLeft`)는 **목록과 무관하게** subscription 조회 1개를 한다(root 가 없으면 끝).
  - 이 보장을 고정한 시험은 실제 SQL 이 아니라 저장소 호출 수(`RecordingUsageHandlerTest`·`RecordingUsageCloseHandlerTest` 의 mock)와 결과 행 수(`RecordingUsageHandlerIT`·`RecordingUsageCloseHandlerIT`)를 본다 — 저장소를 거치지 않는 SQL 이 생겨도 잡지 못한다.
- 표(`V20261112_2219`): `billing_usage_periods`(grant 하나 = 기간 하나, `allowance_samples` NULL = 무제한, used) · `billing_usage_sessions`(전사 세션 id PK, **FK 없음** — 노트 삭제 CASCADE 뒤에도 남는다, 세션의 기간과 이미 센 길이 `counted_samples` 만 갖는다. 상태 열 없음).
- 기간: 시작 시각에 유효한 PAID 지급, 없으면 갱신 대기(RENEWAL_PENDING — 기간 끝과 갱신 tick 사이면 시작이 회차를 열어 만든다, 「미확인·제한」의 틈), 없으면 그 달(Asia/Seoul 달력월)의 FREE 지급(`FREE:2026-11`). FREE 지급·잔고 행은 첫 시작이 `ON CONFLICT DO NOTHING` 으로 지연 생성한다. root 가 없으면 결제 명령과 같은 잠금(workspace → `lockOrOpenRoot`)으로 **계약 없이** 연다 — 계약은 구매를 시작할 때(`BillingCommandHandler.contractOf`) 붙인다. 그래서 PG 어댑터가 없거나 상점을 선언하지 않아도 집행 공간의 녹음은 막히지 않는다(고치기 전에는 root 를 열 때 상점을 요구해 녹음 시작이 403 이었다, 2026-11-11).
- **유료(PAID)는 녹음 무제한이다.** 판정은 `EntitlementGrant.recordingAllowanceSamples()` 한 곳 — 지급의 제공량(`recording_allowance_ms`)이 null 이면 무제한이고, 그 값이 그대로 `allowance_samples` NULL 이 된다. 출처 종류로 판정하지 않는다. 무제한 기간은 한도 검사를 하지 않고 사용 합계만 표시용으로 센다. 한도는 제공량이 있는 기간(FREE)에만 건다.
- 시작(`StartTranscriptionSessionService`): 노트 잠금 전에 `RecordingUsagePort.prepare`(root·지급·잔고 준비, 각자 짧은 TX) → 새 세션을 만드는 TX 안에서 `open` — 잔고 행을 **잠그지 않고** 읽어 봉인된 `used ≥ allowance` 면 409 `RECORDING_QUOTA_EXCEEDED`(세션이 생기지 않는다), 아니면 사용 기록 행만 넣는다. 수량을 미리 잡지 않는다(예약 없음, O4). **잔여가 남은 동안 시작한 녹음은 진행 중인 다른 녹음이 있어도 모두 통과한다** — 한도는 끝난(정산된) 녹음만 센다. 진행 중 회의를 끝까지 녹음하는 정책이 이미 한도 초과를 허용하므로 막을 기준이 없고, 끝난 뒤 각자의 실제 길이가 더해져 제공량을 넘을 수 있다. 정산된 사용이 제공량에 닿은 뒤의 시작부터 거절된다(`RecordingUsageHandlerIT` 「잔여가 남은 동안 시작한 녹음은 모두 통과하고…」). 열린 세션 재사용은 새 행을 넣지 않는다. 노트를 잠근 뒤 `isCurrent(target, now)` 로 준비한 기간이 지금도 같은 지급(유효한 PAID, 없으면 FREE)인지 다시 보고, 잠금을 기다리는 사이 PAID 가 끝나거나 회수되거나 달이 바뀌었으면 아무것도 쓰지 않고 잠금을 풀어 준비부터 한 번 더 한다(최대 2회, 연달아 낡으면 500) (codex 리뷰 2회차 6번).
- 정산: 봉인 세 경로(`sealAudio`·`resealClosed`·`SettleTimedOutMeetingAudioHandler.settle`)가 같은 TX 에서 `settle(sessionId, audioSamples)` 를 부르고, 중단의 `sealFromLeftovers` 는 봉인값만 쓰며 정산은 바로 뒤의 닫힘(`RecordingUsageCloseHandler.close`)이 한다. `settle` 은 세션 행의 counted 를 절댓값으로 올리고(줄지 않음) 차분만 used 에 더한다. 같은 값 재호출·재봉인·재부착 뒤 봉인·재시도에 멱등. `sealAudio` 는 epoch 검사 뒤에서 불러 밀려난 부착은 닿지 않고, 재봉인·시간 초과 정산·닫힘은 닫힌 세션이라 가릴 부착이 없다. 잠금은 기간 잔고 → 사용 기록이다. 같은 기간의 다른 노트 두 정산이 겹쳐도 잔고 잠금이 줄 세워 used 는 둘의 합이다(`RecordingUsageHandlerIT` 「같은 기간의 다른 노트 두 정산이 겹쳐도…」).
- 늦은 오디오: 닫힌 세션에 행이 늦게 들어오면(줄 비우기·S3 대조) `resealClosed` 가 봉인된 세션은 봉인값을 다시 쓰며 늘어난 만큼 정산하고, **봉인 없이 닫힌 세션**(realtime 의 `seal()` 이 실패를 삼킨 뒤 완료·중단이 성공한 경우, `audio_samples` NULL)은 봉인값·판정을 건드리지 않고 닫힘과 같은 길(`close`)로 사용량만 다시 정산한다. 봉인을 앞당기지 않으므로 분석은 여전히 스트림의 마지막 소리를 기다린다. 열린 세션의 늦은 행은 닫힐 때 센다. 재봉인이 실패하면(잠금 시간 초과 등) `AudioIngestHandler` 가 그 세션·구간을 메모리에 두고 다음 줄 비우기·대조 때 함께 다시 시도한다(성공하거나 세션이 없으면 지운다).
- 닫힘: 세션이 닫히는 세 곳(`complete`·`interrupt`·`InterruptOpenTranscriptionSessionHandler.interrupt`, READY 만료·워치독 포함)과 노트 삭제가 `RecordingUsageCloseHandler` 한 길로 닫는다 — 저장된 오디오 행을 다시 재어(`AudioObject.measure`) 봉인값과 큰 쪽으로 `settle`, 오디오도 봉인값도 없으면 할 일이 없다. 다시 재는 까닭: stop 봉인이 커밋된 뒤 완료 전에 죽고 재부착해 더 저장한 ACTIVE 세션을 워치독이 닫으면 봉인값이 있어 `sealFromLeftovers` 를 건너뛰어 더 저장한 소리가 빠졌다(codex 리뷰 2회차 7번). **녹음 본체의 `audio_samples` 는 이 경우 여전히 첫 봉인값으로 남는다** — 사용량만 실제 길이를 세고 본체는 고치지 않았다(범위 밖, 발견 사항). 늦은 오디오는 닫힌 세션에도 늘어난 만큼 센다(위 「늦은 오디오」).
- 집행 전·목록 밖에서 시작해 사용 기록 행이 없는 세션은 정산하지 않는다(소급 차감 없음, 로그 없음 — 공간을 찾아 집행 여부를 보던 INFO 는 APP-1582 에서 지웠다).
- 잠금: 정산은 노트 → 세션 → 사용량 잔고 → 사용 기록, 시작은 노트 → 세션까지(사용량 행은 읽고 넣기만 한다). subscription 행은 잠그지 않는다(결제 결과 TX 와 교착 방지).
- 진행 중인 녹음: 사용 기록에 열림 상태를 두지 않고 **녹음 본체의 세션 상태**(`transcription_sessions.status` READY·ACTIVE, 노트 → 프로젝트 → 공간 조인)를 본다(`countOpenRecordingsByWorkspaceId`). 세션을 닫는 모든 경로가 이미 그 상태를 바꾸므로 풀어야 할 두 번째 표시가 없다. 조회 응답의 `recordingInProgress` 가 이것을 쓴다.
- 노트·공간 삭제, 환불로 인한 grant REVOKED 는 사용량을 돌려주지 않는다(행 유지).
- **삭제 직전 정산(APP-1562 2차).** 노트를 지우기 직전 같은 TX 에서 `RecordingUsageCloseHandler`(`NoteDeletionCleanup` 구현)이 그 노트의 모든 세션을 닫힘과 같은 계산으로 닫는다 — 남아 있는 오디오 행을 `AudioObject.measure`(봉인과 같은 계산)로 재어 저장된 `audio_samples` 와 큰 쪽으로 `settle`. 수정 전에는 세션·오디오 행이 CASCADE 로 사라져 녹음 중·봉인 전 노트의 사용량이 영영 안 남았다(녹음 → 종료 전 삭제로 Free 한도 우회). 잠금은 프로젝트 → 노트(삭제가 쥔다) → 기간 잔고 → 사용 기록이고 workspace 를 잠그지 않는다. 한 노트의 세션들은 **기간 잔고 id 순(같은 기간 안에서는 세션 id 순)** 으로 정산한다 — 세션 id(시작) 순이면 같은 달 Free → Pro → (환불) → Free 로 바뀐 공간에서 노트 A 는 [Free, Pro], 노트 B 는 [Pro, Free] 순이 되어 두 삭제가 잔고 행을 반대 순서로 잠가 교착할 수 있었다(`RecordingUsageCloseHandlerTest`). **정산은 삭제와 같은 TX 다** — 정산이 실패하면(잠금 시간 초과 등) 예외가 `NoteDeletionHandler` 까지 올라가 삭제도 롤백된다. 정산을 건너뛰고 지워 사용량이 사라지는 쪽(한도 우회)을 막으려고 고른 것이고, 「정산 실패가 삭제를 막지 않는다」는 보장은 없다 (codex 3회차 6번). 노트 잠금 뒤에 줄 선 봉인·재봉인·완료는 깨면 세션이 없어 조용히 건너뛴다. **무엇을 정산하는지는 봉인과 같은 규칙이다**(codex 리뷰 3회차 5번): 집행 목록이 비면 SQL 0, 비어 있지 않으면 세션 목록을 읽고 **사용 기록 행이 있는 세션만** 오디오를 읽어 정산한다. 지금 집행 대상인지는 보지 않는다 — 녹음을 시작한 공간을 목록에서 뺀 뒤 지워도 저장된 소리를 센다(`RecordingUsageCloseHandlerIT` 「녹음을 시작한 뒤 집행 목록에서 빼고…」). 세션 닫힘(`close`)도 같은 규칙이다.

| 삭제 경로 | 수정 전 | 수정 후 | 테스트 |
|---|---|---|---|
| 사람 노트 삭제 `DeleteNoteService` | 사용량 없음 | 정산 | `RecordingUsageCloseHandlerIT` ①~⑤·⑦~⑨ |
| 워크스페이스 삭제 걸음 `ContinueWorkspaceDeletionHandler` → `deleteBySystem` | 같음 | 노트마다 같은 정산(공간 삭제는 열린 녹음이면 거절되므로 봉인 전·READY 만료 세션이 대상). billing 행은 논리 참조라 `purge()` 뒤에도 남는다 | 같은 IT ⑥ |
| 계정 탈퇴 → 워크스페이스 삭제 `WithdrawFromWorkspaceHandler` | 같음 | 위 걸음을 그대로 탄다 | 워크스페이스 삭제 IT 로 대신함 |
| 프로젝트 삭제 `DeleteProjectService` | 노트가 있으면 거절(`ProjectHasNotesException`) | 해당 없음 | — |
| `WorkspaceDeletionStore.purge()` 원시 SQL | 노트가 남았으면 실행하지 않음(`hasNotes`) — 세션을 원시 SQL 로 지우지 않는다 | 해당 없음 | — |
| 세션만 지우는 다른 경로 | 없음(`transcription_sessions` DELETE 는 노트 CASCADE 뿐) | — | — |

- 한계: 삭제 직전 정산 뒤 S3 에 늦게 올라와 행이 생기는 오디오(행 생성 지연)는 세지 않는다 — 세션이 없어 재봉인도 없다. 실패한 재봉인의 재시도 목록은 메모리라 그 사이 재기동하면 그 세션의 늦은 행은 덜 센 채 남는다. 같은 세션이 5번 연달아 실패해도 그만두고 덜 센 채 남는다(`MAX_RESEAL_ATTEMPTS`, WARN `닫힌 세션의 재봉인 실패 … retry=false`). 집행 목록이 완전히 비면 SQL 0 규칙 때문에 그 뒤 봉인되는 녹음은 세지 않는다(남는 수량은 없어 다시 넣어도 한도를 깎지 않는다).
- 조회: `GET /v1/workspaces/{id}/billing/usage`(멤버). `enforced`·`periodKind`(FREE|PAID)·기간·`unlimited`·`*Samples`·`*Minutes`·`sampleRate`. `remainingSamples` = `max(allowance − used, 0)`. 유료 기간의 `usedSamples` 는 **그 결제 기간(같은 시작·끝)에 속한 이 구독의 지급(PAID·RENEWAL_PENDING)들의 기간 잔고 합**이다 — 갱신 대기 중 시작한 녹음은 RENEWAL_PENDING 잔고에 쌓이고 승인되면 같은 기간의 새 PAID 지급(사용 0)이 생기므로, 새 잔고만 읽으면 승인 뒤 그 녹음이 조회에서 사라졌다(`RecordingUsageHandlerIT` 「갱신 대기 중 녹음한 뒤 갱신이 승인되면…」). 합은 저장소 한 메서드(`RecordingUsageRepository.sumUsedSamplesOfPaidPeriod`)이고, 운영자가 환불 조건(「그 결제 기간의 녹음 합계」)을 볼 때 같은 값을 쓴다(그 API·조건 검사는 아직 없다). Free 는 그 달 FREE 잔고 하나다. `recordingInProgress`(불리언, 2026-11-11 `reservedSamples` 를 바꿈)는 **이 공간에 닫히지 않은 녹음이 있는가**다(true 면 「녹음 중인 회의는 끝난 뒤 반영」). 집행 대상이 아니면 null. 조회는 행을 만들지 않는다.
- **정책: 진행 중인 회의는 끝까지 녹음한다.** 한도 검사는 시작할 때만이다. 녹음 도중 FREE 한도를 넘겨도 끊지 않고 봉인 때 실제 길이로 기록하며(used 가 allowance 를 넘을 수 있다), 그 뒤의 시작이 거절된다. 잔여가 남은 동안 시작한 녹음은 몇 개든 모두 통과한다(마지막 한 번만 넘는 것이 아니다). 그래서 녹음 중 한도 도달 종료·시작 때의 예약은 만들지 않는다.
- 귀속: 한 세션은 시작 때의 기간에 통째로 귀속된다(월 경계를 넘는 녹음·늦은 업로드도 시작 기간). 기간 경계로 나누지 않는다.

## 새 설정 (APP-1559)

| 키 | 기본값 | 뜻 |
| --- | --- | --- |
| `billing.free.recording-allowance-minutes` | 1200 | Free 달력월 제공량(제품 결정: 공간당 월 20시간) |
| `billing.enforced-workspace-ids` | (빈 값) | 집행 목록. 빈 값 = 결제 기능 꺼짐 / 공간 id(쉼표로 여럿) = 그 공간만 / `*` 하나 = 모든 공간(`*` 와 id 를 섞으면 기동 실패). 2026-11-11 `*` 추가 |
| `billing.past-due-grace` | `P3D` | 갱신 승인 확정 거절 뒤 미납 유예 길이(APP-1623). 그동안 Pro 이고 카드 재등록이 같은 갱신을 다시 청구한다. 양수여야 기동한다 |
| `billing.renewal-retries` | `2` | 미납 유예 중 다시 청구해 볼 만한 거절을 같은 카드로 자동 재시도하는 횟수(APP-1629). 0 이면 자동 재시도 없음 |
| `billing.renewal-retry-interval` | `P1D` | 거절 확정부터 다음 자동 재시도까지. 간격 × 횟수가 `past-due-grace` 보다 짧아야 기동한다 |
| ~~`billing.operator-user-ids`~~ | — | APP-1615 에서 지웠다. 운영자는 `operator.emails`(서비스 공통, 이메일 기준). `billing.refund.window`·`max-usage` 는 2026-11-11 지웠다 |
| `billing.tick.renew-interval` | PT1M | 갱신 tick 간격 |
| `billing.renewal-gap` | PT5M | 기간 끝 뒤 갱신 회차가 열리기 전을 갱신 대기로 보는 시간. 갱신 tick 간격보다 짧으면 기동 실패 |
| `billing.renewal-overdue-after` | PT24H | (2026-11-14) 기간 끝에서 이만큼 넘게 지나도록 갱신 회차가 안 열렸으면 열지 않고 청구 없이 끝낸다(「갱신」). `renewal-gap` 보다 짧으면 기동 실패 |
| `billing.unknown-alert-after` | PT10M | (2026-11-13, APP-1600) 전송한 승인이 첫 전송 뒤 이만큼 확정되지 않으면 감시가 수동 확인을 세운다. `unknown-recheck` 보다 짧으면 기동 실패 |
| ~~`billing.early-charge-lookups`~~ | — | APP-1687 에서 지웠다(아래 둘로 바꿈) |
| `billing.charge-fast-lookup-interval` | PT5S | (2026-11-19, APP-1687) PG 가 「없다」고 답한 결과 불명 승인을 `net-cancel-after` 까지 이 간격으로 본다(첫 전송 기준). 0·음수이거나 `net-cancel-after` 이상이면 기동 실패 |
| `billing.tick.charge-recover-interval` | PT5S | (2026-11-19, APP-1687) 결제 승인 복구 tick 간격(「worker」 ⑥) |
| `billing.net-cancel-after` | PT60S | (2026-11-14, 2026-11-19 APP-1687 에서 PT90S → PT60S) 첫 구매의 조회가 「없음」일 때 이만큼 지난 뒤부터 망취소(「첫 구매 망취소」). 읽기 시간 초과 30초 + 조회 30초. `unknown-recheck` × 3 보다 짧아야 기동한다 |
| `billing.net-cancel-window` | PT1H | (2026-11-14) 망취소를 부르는 마지막 때(나이스페이 망취소 유효 시간). `net-cancel-after` 이하면 기동 실패 |
| `billing.tick.watch-interval` | PT30S | (2026-11-13) 감시 tick 간격 — 수동 확인이 서기까지의 허용 지연이다 |

**기본 운영 설정에서의 무영향**: 집행 목록(`billing.enforced-workspace-ids`)이 비고 결제 행도 없으면 실행·복구·갱신·수집 tick 이 존재 확인 쿼리 한 번(`SELECT EXISTS (SELECT 1 FROM billing_subscriptions)`)으로 끝나고, 새 구매는 403 `BILLING_NOT_AVAILABLE` 이다(그 밖의 명령은 대상 행이 없어 각자의 상태 오류). 조회 셋(공간 결제 내역·공간 결제 상세·내 결제 내역)은 결제 행이 없으면 빈 결과다. 복구 tick 이 쉬므로 그 끝의 빌링키 삭제·등록 만료·결제 이상 감시(집계 SQL 1개 — 밀린 일·수동 확인은 부분 인덱스, 감사는 결제 행 수만큼의 순차 읽기, 빈 DB 에서 EXPLAIN ANALYZE 0.06ms)도 돌지 않는다. 청구 중단 리스너는 root 가 없으면 지금처럼 조회 1개로 끝난다. `V20261112_2219` 은 그 수동 확인 셋의 부분 인덱스만 더한다. 마이그레이션 넷(`V20261112_2219` RENEWAL_PENDING CHECK·`_2045` 키 삭제 열·`_2110` 결제자 인덱스·`_2112` 키 삭제 수동 확인 열)은 새 열·CHECK·인덱스만 더한다. Free 제공량 기본값(1200분)은 집행 공간에만 쓰인다. `V20261112_2219`·`_1650`·`_2004` 는 어느 공유 DB 에도 적용된 적이 없어 APP-1582 에서 미사용 열·CHECK(사용량 예약 포함)를 파일에서 지웠고 `_2111` 은 파일째 지웠다. 2026-11-11 미납 유예 삭제로 `_1536` 의 구독 상태 CHECK 에서 `PAST_DUE` 를 뺐다(로컬·하네스 DB 는 다시 만든다). 2026-11-12 이름을 바로잡으며, APP-1600 에서 PG 를 나이스페이로 바꾸며 `_1536`(provider CHECK `FAKE`·`NICEPAY`, 카드 등록 열 정리)·`_2300`·`_2600`(검토 종류에서 `SETUP` 을 뺌)·`_1758`(origin `OPERATOR`, `ck_billing_refunds_operator`)·`_2004`(`RENEWAL_PENDING`, `ck_billing_entitlement_grants_renewal_pending`)도 파일 내용을 고쳐 썼다(어느 공유 DB 에도 적용된 적이 없다).

**켜는 순서**(2026-11-11): ① 배포 직후 빈 값 — 아무 일도 하지 않는다. ② 시험 공간 id 만 적어 실제 PG 로 끝까지 확인한다. ③ 판매 개시 때 `*` — 이때부터 모든 공간이 Free 한도를 받는다. 결제가 열리기 전에는 `*` 를 넣지 않는다(돈을 낼 방법 없이 한도로 막힌다). 결제 행이 생긴 뒤 빈 값으로 되돌리면 새 구매·Free 한도만 멈추고 worker·기존 구독 명령은 계속 돈다.

## 후속 전달 (APP-1560 의 이번 범위)

- **연결한 것: 미납 알림과 미납 종료 알림**(APP-1623). 갱신 승인이 확정 거절돼 root 가 처음 `PAST_DUE` 가 되는 결과 TX(`ApplyChargeResultHandler.closeDeclined`) 안에서 그 시점의 공간 ADMIN 마다 `NotificationRequested`(`SUBSCRIPTION_PAYMENT_DECLINED`, 필수·WEB + EMAIL)와 메일 의도(outbox `PAYMENT_DECLINED_MAIL_REQUESTED`, 집계 id = 갱신 cycle id, `recipientUserId`)를 남긴다. 메일(`MailKind.PAYMENT_DECLINED`)은 결제가 승인되지 않았고 유예 끝(KST)까지 요금제에서 카드를 다시 등록하면 구독이 이어진다고 알리고, 보내기 직전에 cycle 이 아직 OPEN 이고 root 가 PAST_DUE 인지 다시 봐 아니면 건너뛴다. 유예 끝에 갱신 tick 이 `ENDED/UNPAID` 로 닫는 TX(`RenewSubscriptionHandler`) 안에서 ADMIN 마다 `SUBSCRIPTION_ENDED_UNPAID`(필수·WEB 만)를 낸다. 둘 다 `NotificationDispatcher` 가 동기 리스너로 같은 TX 에서 행을 넣으므로 실패하면 반영 전체가 롤백되고 다음 tick 이 다시 반영한다. payload 는 `workspaceId`·`workspaceName`, `resourceId`(중복 방지 키 기본값)는 갱신 회차 id 다 — 같은 회차에서 다시 거절돼도 알림은 한 번이다. 첫 구매 거절·해지 만료·환불 종료에는 알림이 없다. 목록 API 는 `schema>=2` 에만 낸다.
- **연결한 것: 결제자 이탈 청구 중단 알림(APP-1588).** 유료 기간(root ACTIVE)에 **지금 ACTIVE 카드의 결제자**가 나가기·추방·탈퇴·강등으로 빠져 청구가 멈추면, 그 멤버십 변경 TX 안의 청구 중단 리스너(`HaltBillingOnResponsibleLeft`)가 그 시점의 공간 ADMIN 마다(떠났거나 내려온 본인 제외) `NotificationRequested`(`SUBSCRIPTION_BILLING_STOPPED`)를 낸다. 같은 길이다 — 동기 디스패처, 필수 종류·WEB 만, payload 는 `workspaceId`·`workspaceName`, `resourceId` 는 subscription id. 중복 방지 키는 `SUBSCRIPTION_BILLING_STOPPED:<subscriptionId>:<올린 뒤 청구 세대>` 라 같은 중단은 수신자마다 한 번이고, 카드 교체·재개 뒤 다시 멈추면 새 알림이다. 공간 삭제·등록자만 떠난 중단·FREE/ENDED 구독에는 보내지 않는다. 문장은 web 이 만든다(이어 쓰는 길: 카드 등록 → 재개, 「카드 변경」).
- **연결한 것: 결제 완료·환불 완료 메일(2026-11-13).** 둘 다(뒤에 더한 결제 미승인까지 셋) 끌 수 없는 필수 메일(`MailKind.PAYMENT_COMPLETED`·`PAYMENT_REFUNDED`)이고 알림 설정 항목·앱 안 알림이 없다. 받는 사람은 **결제자**(그 시도의 카드를 등록한 사람) 한 명이고, 공간을 떠났어도 보낸다(탈퇴했으면 건너뜀). 길은 outbox → SQS → SES 다.
  - **결제 완료**: 승인을 처음 반영해 권한을 주는 그 결과 TX(`ApplyChargeResultHandler.approved` 의 지급 가지, `결제 승인 반영 완료` 줄과 같은 자리)가 `PAYMENT_COMPLETED_MAIL_REQUESTED`(집계 id = 시도 id) 한 행을 쓴다. 바로 받은 응답·복구 조회·거래 대사·운영자 확정이 모두 이 handler 를 지나고 이미 SUCCEEDED 면 반영하지 않으므로 시도 하나에 한 행이다. 권한을 줄 수 없어 보상 환불로 간 승인(결제자 이탈 등)·금액 모순은 쓰지 않는다.
  - **환불 완료**: 환불을 SUCCEEDED 로 처음 반영하는 `ApplyRefundResultHandler.settleMoney`(문의 환불·대사 환불·보상 환불 공통)가 `PAYMENT_REFUNDED_MAIL_REQUESTED`(집계 id = 환불 id, 봉투에 이 환불로 구독이 끝났는지 `proEnded`) 한 행을 쓴다. 본문 끝 문장은 두 갈래다 — 보상 환불이면 「결제를 반영할 수 없어 전액 취소」, 구독이 끝났으면 「Pro 이용 종료」, 그 밖엔 없다.
  - **결제 미승인(APP-1600, 2026-11-14)**: 세 번째 필수 메일(`MailKind.PAYMENT_NOT_APPROVED`)이다. 결과 불명으로 고객이 「결제 결과 확인이 지연되고 있습니다」를 본 첫 구매가 거절로 확정되면 알린다. 거절을 처음 반영해 시도를 FAILED 로 만드는 그 결과 TX(`ApplyChargeResultHandler.declined`)가 `PAYMENT_NOT_APPROVED_MAIL_REQUESTED`(집계 id = 시도 id) 한 행을 쓴다. 조건은 셋 다다 — 첫 구매(`CycleKind.PURCHASE`), 이 거절이 처음 FAILED 로 만드는 것(이미 FAILED 면 다시 쓰지 않는다), 그리고 그 시도가 결과 불명을 거쳤거나(결과 불명 반영이 남긴 `errorCode` `PG_RESULT_UNKNOWN`·`PG_NOT_FOUND` 가 확정 전까지 남는다 — 복구 tick 이 UNKNOWN 을 PROCESSING 으로 다시 집어도 코드는 그대로다) 운영자 NOT_APPROVED(`OPERATOR_NOT_APPROVED`)다. 첫 전송에 PG 가 바로 거절하면(결과 화면이 알린다)·갱신이면(종료 알림이 알린다) 쓰지 않는다. 본문은 워크스페이스·상품·금액과 「요금은 청구되지 않았습니다」·카드 다시 등록·명세서에 보이면 문의 안내이고, 거절 코드·카드·주문번호는 싣지 않는다. 버튼(「요금제 보기」)은 같은 `WebLinks.myPayments` 다(요금제 탭만 여는 web 주소가 없다).
  - **실패 격리**: 의도는 결과 TX 에 같이 쓴다(결과가 롤백되면 의도도 없다). 발송은 큐 소비자(`SendBillingPaymentMailService`, 읽기 전용, PG 호출 없음)가 결제 행을 다시 읽어 만들고, 실패하면 아웃박스·큐가 다시 보낸다 — 결제 상태는 바뀌지 않는다. 중복 방지는 기존 필수 메일과 같다: 발행은 상태 전이 한 번에 한 행, 아웃박스 id 가 FIFO 중복 제거 id. 소비자가 보낸 뒤 확인 전에 죽어 재배달되면 한 통이 더 갈 수 있다(발송 기록 표를 두지 않았다).
  - **버튼**: 결제 미승인의 「요금제 보기」는 그 공간의 요금제 탭 `{web}/w/{workspaceId}?settings=billing`(`WebLinks.workspacePlans`)으로 간다 — 다시 결제하러 가는 메일이고 요금제 탭은 멤버도 연다. 결제 완료·환불 완료의 「내 결제 내역 보기」는 두 메일 모두 개인 결제 내역 `{web}/settings/payments`(메일 추적 인자 `utm_*` 를 붙인다, `WebLinks.myPayments`)로 간다. web 이 설정 창의 「내 결제 내역」 탭으로 넘긴다. 워크스페이스 결제 관리(`/w/{workspaceId}/billing`)는 그 공간의 ADMIN 만 열어, 공간을 떠났거나 ADMIN 에서 내려온 결제자가 열 수 없기 때문이다.
  - 문구는 api `billing/infra/email/BillingMailText.kt` 한 곳(ko·en). 시험 결제(`TestPaymentNotice`)면 「시험 결제라 실제로 청구되지 않습니다」 한 줄을 넣는다. 카드는 PG 가 가린 표시값만 싣고 카드 번호·빌링키·주문번호는 싣지 않는다. 시험은 `SendBillingPaymentMailServiceIT`(경로별 한 번·보상 환불·롤백·재발행)·`BillingPaymentEmailContentsTest`.
- **연결하지 않은 것**: 결제 메일 셋(갱신 예정·결제 실패·최종 실패) — 종류·문구·시점 정책이 정해지지 않았다. 붙일 때는 같은 outbox → SQS → SES. 서버 제품 이벤트 다섯 종(구독 시작·갱신 성공·갱신 실패·환불·수동 확인 필요) — 별도 작업.

## 미확인·제한

- **PG 클라이언트 스팬의 URL(OTel `url.full`)** — 해결(2026-11-12, APP-1600): 나이스페이 빌키 승인·삭제는 빌키를 **경로**에 싣고(`/v1/subscribe/{bid}/payments`·`/expire`), 에이전트(v2.30.0)를 붙여 `NicepayBillingProviderIT` 를 돌리니 JDK `HttpClient` CLIENT 스팬의 `url.full` 에 실렸다. `BillingPgHttpLog` 가 PG 호출 구간을 샘플링되지 않은 부모 아래에서 돌려 그 스팬을 만들지 않는다. 샘플러를 부모 기준이 아닌 것으로 바꾸면 다시 샌다(`OtelTraceSamplerTest`).
- **배포 게이트: `billing.plan.policy-version` 을 바꾸면 기존 구독이 다음 갱신일에 끝난다**(새 동의 없이 청구하지 않으므로 `ENDED/EXPIRED`, `reason=policy_changed`). 시험값 `TEST_MONTHLY_V1` 을 판매값으로 바꾸는 배포 전에 기존 구독을 어떻게 할지 정한다. 그 종료는 결제 이상 감시가 24시간 동안 센다.
- **배포 게이트: 상점 자격증명(scope)을 바꾸기 전에 미정산 시도·환불이 0건인지 확인한다.** 어댑터는 provider 마다 하나이고 자기 `merchantScope` 와 다른 scope 의 요청은 보내지 않는다. 상점(merchant·mode)을 바꾸면 옛 상점 계약에 걸린 UNKNOWN·PROCESSING 시도·환불은 조회할 어댑터가 없어 매번 Unknown 이 되고, 반복 한도를 넘으면 수동 확인으로 멈춘다(돈이 오갔는지 사람이 PG 관리 화면에서 본다). 바꾸기 전에 `billing_payment_attempts`·`billing_refunds` 에서 상태 PENDING·PROCESSING·UNKNOWN 이 0건인지 본다. 같은 provider 의 두 상점을 함께 등록해 옛 거래를 복구하는 무중단 상점 이전은 범위 밖이다 (codex 3회차 3번).
- 기간 끝과 갱신 tick 사이의 틈(`billing.renewal-gap`, 5분, 갱신 tick 간격 이상): 해지 예약·청구 중단·상품 버전 변경이 아니고 같은 계약의 ACTIVE 수단이 있고 정해지지 않은 거래가 없는 ACTIVE 구독은, 기간이 끝난 뒤 갱신 회차가 열리기 전에도 갱신 대기(Pro)로 보인다(`RenewSubscriptionHandler.awaitsOpening` 한 판정을 요금제 조회·사용량 조회·녹음 시작이 같이 쓴다). 녹음 시작(`RecordingUsageHandler.prepare`)은 그 자리에서 갱신 tick 과 같은 `renew` 를 불러 회차·RENEWAL_PENDING 지급·PENDING 시도를 열고 그 녹음을 갱신 대기 기간(무제한)에 귀속한다 — 청구는 실행 tick 이 한 번 하고, 뒤따른 갱신 tick 은 열린 회차를 보고 아무것도 안 한다. 조회는 행을 만들지 않고 다음 기간을 갱신 대기로 답한다. 틈이 지나도록 회차가 안 열리면(tick 이 멈춤) Free 다. 그 상태가 `billing.renewal-overdue-after`(24시간)를 넘기면 갱신을 열지 않고 청구 없이 끝낸다(「갱신」 갱신 기한) — 그 뒤 다시 쓰려면 새로 산다. 해지 예약·수단 없음(결제자 이탈)은 기간 끝에 바로 Free(`RecordingUsageHandlerIT`·`GetWorkspaceBillingServiceIT`). 틈 안에서 해지 예약은 지금처럼 409 `BILLING_STATE_CHANGED` 다(회차가 열린 뒤에는 받는다).
- 해지 예약 플래그(`cancel_at_period_end`)와 청구 중단 표시가 같은 열이다. 청구 중단은 결제자가 떠날 때(와 공간 삭제)만이다 — 등록자만 떠나면 청구는 그대로이고 그 등록만 닫힌다(시작 전 CANCELED, 발급 중이면 결과 TX 가 그 카드를 쓰지 않고 지운다, 2026-11-12).
- 나이스페이 연결 코드는 문서(공식 저장소에서 지워진 빌링 문서의 마지막 사본)와 MockWebServer 시험으로 맞췄고, 2026-11-12 TEST 상점 샌드박스로 발급·승인(응답 유실 → 조회 복구)·운영자 전액 환불·빌키 삭제를 한 번 돌렸다(`evidence/nicepay-sandbox-2026-11-12.md`). 거래 대사(목록 수집 → 분류 → 단건 조회로 반영)도 샌드박스 목록으로 한 번 돌렸다(`evidence/nicepay-reconciliation-sandbox-2026-11-12.md`). 운영 키로는 부르지 않았다. 샌드박스는 정해진 값만 돌려줘 거절·상점 설정 코드·자정 경계는 확인하지 못했다. 문서로 정할 수 없어 보수적으로 둔 것: 발급 성공 코드는 `0000` 만(코드표의 `F100` 「빌키가 정상적으로 생성되었습니다」는 성공으로 보지 않아 결과 불명 → 등록을 닫는다), 조회 실패 코드가 「없는 주문」인지 가르지 않는다(승인 조회의 못 찾음을 확정하지 않는다), 주문일자가 요청일인지 승인일인지(승인 조회는 전송일·다음 날·전날, 취소는 승인일·전날을 본다), 취소의 확정 거절(쓰지 않는다 — 조회로 확정하거나 불명), 응답 필드 대소문자(무시하고 읽는다), `cardQuota` 형(표의 String 을 따라 `"0"`).
- **승인 요청이 PG 에 닿았는지 모르는 채 조회가 끝내 못 찾음이면 수동 확인으로 간다**(D04 「감수한 것」). 첫 전송 뒤 `unknown-alert-after`(10분)에 감시가 세우고 WARN 한 줄, 그 뒤 매시간 결제 이상 감시 ERROR 가 간다. 2026-11-14 부터 첫 구매는 망취소가 「없음」이면 거절로 닫아(「첫 구매 망취소」) 망취소 답을 1시간 동안 못 받은 것만 남는다. 갱신은 그대로다.
- 「보내지 못했음」이 오래 반복되면 그동안 집을 때마다 `claim_generation` 이 오른다. 승인의 조회 일정과 수동 확인은 2026-11-13 부터 첫 전송 기준 시간이라 이 세대와 무관하다. 환불·빌링키 삭제는 지금도 집은 횟수로 센다.
- 운영자 확정(`ResolveChargeAttemptService`, APPROVED)은 PG 승인 시각을 받지 않아 확정 시각을 승인 시각으로 둔다. 그 날짜로 뒤의 취소가 원 거래를 못 찾으면 취소가 불명으로 남아 수동 확인으로 간다.
- fake 는 실제 PG 의 계약을 증명하지 않는다(나이스페이 사실은 문서 기준).
- **발급 응답을 잃으면 우리가 모르는 빌키가 나이스페이에 남을 수 있다.** 카드 정보를 보관하지 않아 다시 보낼 수 없고, 신 API 에 주문번호로 빌키를 찾는 문서가 없어 그 키를 지울 길도 없다. 그 키로는 우리가 청구하지 않는다(수단이 없다). 한 카드로 빌키를 여러 개 만들 수 있어 사용자는 새 등록으로 다시 산다.
- 카드 제출은 요청 스레드에서 PG 를 기다린다(읽기 시간 초과 30초). 그동안 요청 스레드 하나를 쥔다.
- 목록을 비우거나 공간을 빼는 것은 새 구매·Free 한도만 멈춘다. 결제 행이 있으면 worker 는 계속 돈다(2026-11-12). worker 를 멈추는 비상 정지 스위치는 따로 없다. 목록을 비우면 열려 있던 녹음의 사용량 정산(`settle`·`usagePeriodIdOf`)은 저장소 전에 반환해 그 세션의 남은 길이를 세지 않는다(Free 한도 표시만 덜 센다, 돈과 무관).

## 거래 대사 (APP-1561)

대사는 타임아웃 등으로 놓친 결제를 맞추는 **마지막 안전망**이다 — 응답도 조회도 놓친 결제를 하루 안에 찾으면 된다. (가) 하루 한 번 최근 며칠의 PG 거래 목록을 통째로 읽어 staging 에 쌓고 (나) 우리 기록과 맞대 분류한 뒤 (다) 우리가 모르는 승인·전액 취소 두 경우만 PG 단건 조회로 확정해 기존 결과 handler 로 반영한다. (라) 반대 방향으로, 우리 SUCCEEDED 승인·환불인데 목록에 짝이 없는 것도 단건 조회로 확인해 일치로 닫거나 수동 확인으로 격리한다(APP-1658, 아래 「반대 방향」). 깊게 만들지 않는다 — 나머지는 격리해 사람이 본다.

- 표(`V20261112_2219`): `billing_remote_transactions`(상점 안 원격 거래 키 UNIQUE, 결제 키·주문·PG 상태 원문·시각·금액·통화·금융 내용 지문·정제 payload, 분류 RECEIVED/MATCHED/PENDING_APPLY/QUARANTINED·reason·연결한 시도/root/계약/환불). 연결한 시도는 같은 root·계약·scope 임을 복합 FK 로 강제한다. 이어 읽기 상태(scan·cursor)는 없다. 같은 파일의 `billing_transaction_collection_days`(상점·날짜마다 `read_at` = 처음 다 읽은 시각, NULL = 아직 덜 읽음)는 이어 읽기용이 아니라 「한 번도 다 읽지 못한 날이 창 밖으로 밀려남」을 알아보려는 기록이다(APP-1585).
- 포트: 결제 포트와 따로 `BillingTransactionListPort`(`listTransactions(scope, day)`·`merchantScope`). **닫힌 날짜(KST) 하나 → 그날 거래 전부**다(APP-1585, D04 7번). 결과는 `Complete(transactions)` / `Incomplete(reason, transactions)`(읽은 데까지) 둘이고, 순서는 약속하지 않는다. 페이지를 넘기고 원결제 묶음을 펼치는 것은 어댑터의 일이다. fake 어댑터 `FakePgTransactionLister`(`hasMore=false` 까지 넘김, 한 날 100쪽이 상한 → `PAGE_LIMIT`)와 나이스페이 어댑터 `NicepayTransactionLister`(설정으로 켬, 아래 「나이스페이 거래 목록」)가 구현한다. 시험 대역은 `support/billing/ScriptedTransactionSource`(그날 전부를 최신순으로, 날짜마다 한 번 결과를 갈아 끼울 수 있다).
- 수집(`CollectTransactionsService`, `BillingCollectionScheduler.collect` 전용 풀 `billingCollectScheduler`): 매일 `billing.collection.cron`(기본 `0 0 4 * * *`, `Asia/Seoul` — 04:00 한국 시간)에만(기동 직후 회차는 없다. 놓친 날은 다음 날 회차가 어제부터 다시 읽어 메운다), 결제 시도 행이 있는 상점(provider·mode·merchant)마다 **어제부터 `days`(14)일을 날마다 통째로 읽어** staging 에 upsert(`ON CONFLICT DO NOTHING`)한다. 목록은 승인일로 묶여(2026-11-18 샌드박스: 11-13 승인을 11-18 에 취소하면 11-13 목록에만 `cancelled` 로 나온다) 승인일이 창 안에 있는 동안만 그 결제의 취소가 보인다. 14일은 약관 제13조의 환불 요청 마감(승인 다음 날부터 7일째 끝, D+7)과 처리 기한(요청받은 날부터 3영업일 안에 취소 요청, 주말 포함 최장 D+12)을 넘겨 D+13 에 처음 읽고 D+14 에 한 번 더 읽는 값이다 — 연휴가 낀 처리, 목록 반영 지연, 기한 없는 환불(서비스 장애)은 창을 넘길 수 있고, 운영자 환불은 서버(`RequestOperatorRefundService`)를 거쳐 원장에 먼저 남는다(APP-1684, 전에는 3일). **오늘은 읽지 않는다**(닫히지 않은 날은 PG 목록 순서가 읽는 중에 바뀔 수 있다). 「어제」는 한국 날짜이고 정하는 곳은 `TransactionDays.closed` 하나다. 읽기는 TX·잠금 밖, 저장은 날마다 짧은 TX(staging upsert + 날짜 기록)이고 root 잠금·PG 상세 조회·금전 반영을 하지 않는다(모든 날을 저장한 뒤 끝까지 읽은 날마다 도는 반대 방향 확인만 예외다 — 후보마다 단건 조회를 TX 밖에서 하고 격리할 때 root 를 잠근다, 「반대 방향」). 그 상점의 거래 목록 포트가 없거나 어댑터의 상점과 다르면 읽지 않고 상점마다 WARN `거래 수집 건너뜀: provider, mode, reason`(`NO_LIST_PORT`·`SCOPE_MISMATCH`) 한 줄을 남긴다(APP-1626). 날짜 기록·지표 `billing.collection.day.results` 에는 넣지 않는다 — 옛 상점이 날마다 `날짜 놓침` ERROR 를 내지 않게 한다. 인스턴스가 여럿이면 같은 시각에 각자 한 번씩 읽는다(upsert 가 멱등이라 잠금·실행 기록이 없다).
- 다 읽음 / 덜 읽음: 날마다 결과를 지표 `billing.collection.day.results{outcome=complete|incomplete}` 와 로그(INFO `거래 수집 완료` / WARN `거래 수집 덜 읽음`, `day`·`reason`·`count`·`insertedCount`)로 가른다. 덜 읽은 날(어댑터의 못 읽음·거절·다음 키 없음·페이지 상한, 다른 상점 거래가 섞인 날)도 읽은 데까지는 저장하고(다른 상점이 섞이면 저장하지 않는다) 다음 회차가 그날을 처음부터 다시 읽는다. 같은 거래는 원격 키 UNIQUE 라 한 번만 저장·적용된다. 앞서 다 읽은 날이 뒤에 덜 읽혀도 `read_at` 은 남는다.
- 창 밖으로 밀려난 날: 회차 첫머리에 창(어제부터 `days` 일)보다 앞선 날의 기록을 지우고(`DELETE … RETURNING`, 인스턴스가 여럿이어도 한 곳만 받는다), 그 가운데 **한 번도 다 읽지 못한 날**마다 `billing.collection.day.results{outcome=expired}` 하나와 ERROR `거래 수집 날짜 놓침: provider, mode, day` 한 줄을 낸다(알림 규칙 `heymoa error logs` 가 받는다). 그날은 더 읽지 않는다 — 사람이 PG 관리 화면과 맞춘다. `read_at` 은 처음 다 읽은 시각이라, 한 번 다 읽은 날을 그 뒤 다시 읽다 실패해도 이 알림에 들지 않는다 — 그 실패는 그날의 `덜 읽음` WARN 으로 남고, 모든 날을 다 읽은 회차만 성공 시각을 옮기므로 실패가 36시간 넘게 이어지면 「36시간 넘게 성공 없음」 규칙이 울린다.
- 같은 키를 다시 읽으면: 같은 금융 지문이면 아무것도 하지 않는다 — 이미 분류·적용·격리한 행의 상태를 되돌리지 않는다(`CollectTransactionsServiceIT`). 지문이 다르면(PG 가 준 값이 바뀜) 원 행을 덮지 않고 `conflicting_fingerprint` 만 적어 RECEIVED 로 되돌리고, 분류가 `FINGERPRINT_CONFLICT` 로 격리한다(같은 다른 지문은 한 번만, 수집 TX 가 시도를 잠그지 않게). fake 목록은 승인과 취소가 서로 다른 거래 키라 「승인이 취소로 바뀜」은 새 키(취소 행)로 온다.
- 분류(`ClassifyRemoteTransactionsHandler`, 행마다 TX): 같은 상점의 **주문 번호**로만 시도를 찾는다(APP-1585 — 조회·취소와 같은 열쇠, PG 목록 행에 결제 키가 없을 수 있다). 결제 키가 있으면 그것이 다른 시도를 가리키거나 시도의 결제 키와 다를 때 `KEY_MISMATCH` 다. 주문 번호가 없는 행은 `UNMATCHED`. 승인(DONE)+우리 SUCCEEDED 같은 결제 키 → MATCHED. 승인+우리 결과 불명·진행 중·실패 → PENDING_APPLY `UNKNOWN_APPROVAL`. 전액 취소(CANCELED)+그 취소 키의 SUCCEEDED 환불 → MATCHED. 전액 취소+그 밖(PG 화면 직접 취소, 진행 중 환불의 결과) → PENDING_APPLY `UNKNOWN_CANCEL`(진행 중 환불이 있으면 `matched_refund_id` 로 이어 둔다). 미매칭(`UNMATCHED`)·키 어긋남·금액/통화 모순·부분 취소·지문 충돌 → QUARANTINED, 연결한 시도에는 `requires_manual_review`(root → 시도 순서로 잠금, 시도의 errorCode 는 덮지 않음). 그 밖의 상태 → QUARANTINED `UNSUPPORTED_STATUS`(시도는 건드리지 않음). 목록에 없다는 이유로 우리 기록을 실패·재청구·회수하지 않는다.
- SQL: 분류 전 행·적용할 행이 없으면 분류·적용 tick 은 `hasWork` 한 번(EXISTS 셋, 부분 인덱스)으로 끝난다. 수집 회차는 지난 날짜 기록 삭제 1개 + 결제 시도의 상점 목록 조회 1개 + 상점마다 날짜 수(14)만큼의 저장 TX 다. 반대 방향 확인은 거기에 끝까지 읽은 날마다 후보 질의 1개(후보가 없으면 거기서 끝)를 더한다.

### 적용 (APP-1561 적용 절반)

- **목록은 발견용, 확정은 단건 조회로.** 목록 행의 금액·상태로 금전 효과를 만들지 않는다. 적용은 `UNKNOWN_APPROVAL`·`UNKNOWN_CANCEL` 두 경우뿐이고 미매칭·금액 모순·부분 취소·지문 충돌은 분류의 격리 그대로다.
- worker(`ApplyRemoteTransactionsHandler`, 분류·적용 tick `RunTransactionCollectionTickService`·`BillingCollectionScheduler.apply` 전용 풀 `billingReconcileScheduler`, `billing.collection.apply-interval` 1분의 「분류 → 적용」 둘째): claim TX(`PENDING_APPLY`·다시 볼 때가 된 행·리스가 지난 `APPLYING` 을 SKIP LOCKED, `claim_generation`+1, 리스 `billing.collection.lease`) → `findCharge`/`findCancel`(TX 밖, 기존 결제 포트) → 결과 TX. 결과 TX 는 **staging 행 → root** 순서로 잠그고(분류와 같은 순서, 그 뒤는 결과 handler 의 root → cycle → attempt/refund → grant) 행이 아직 `APPLYING` 이며 세대가 그대로일 때만 반영한다. 리스가 지난 옛 작업자의 결과는 버린다(INFO `reason=claim_superseded`) — 결제 결과 TX 와 달리 PG 확정 사실도 버리는데, 새 작업자가 다시 조회하기 때문이다. 표 열은 `V20261112_2219`(claim_generation·lease_until·next_apply_at·apply_code·applied_at, 상태 `APPLYING`·`APPLIED`).
- `UNKNOWN_APPROVAL`: 시도가 이미 SUCCEEDED 면 묻지 않고 잠근 뒤 같은 결제 키인지 보고 효과 없이 `APPLIED/ALREADY_SETTLED`(일반 복구가 먼저 확정). 아니면 `findCharge` 가 승인(목록과 같은 결제 키)일 때 `ApplyChargeResultHandler.apply` 로 반영한다 — 지급·구독 반영·보상 환불·금액 불일치 격리는 그 handler 규칙 그대로이고, 반영 뒤 시도가 그 결제 키로 SUCCEEDED(errorCode 없음 또는 `COMPENSATION_REQUIRED`)면 `APPLIED/EFFECT_APPLIED`, 아니면 `QUARANTINED/APPLY_CONTRADICTION`. 승인 요청(mutation)은 보내지 않는다.
- `UNKNOWN_CANCEL`: 시도가 SUCCEEDED 여야 묻는다(같은 결제의 승인 행이 먼저 적용돼야 한다 — 그 전엔 조회 없이 다시 본다). `findCancel` 이 완료이고 그 취소 키가 목록 행의 키와 같으면, 그 승인의 효과 슬롯 환불(origin 무관, PENDING 이어도)이 있으면 `ApplyRefundResultHandler.apply` 로, 없으면 **PG 로 취소를 보내지 않고** RECONCILIATION 환불(처음부터 SUCCEEDED·원 취소 키, `ck_billing_refunds_reconciliation`)을 만들어 같은 TX 에서 `ApplyRefundResultHandler.settleMoney`(root → cycle 잠금 뒤)로 반영한다. 같은 결제의 환불 효과는 `uq_billing_refunds_effect_slot` 이 하나로 막는다.
- **C03**: `settleMoney` 의 가드 그대로 root 는 `current_paid_cycle` 이 취소된 결제의 cycle 일 때만 ENDED/REFUNDED(+빌링키 삭제 의도)다. 지난 cycle 결제의 외부 취소는 그 cycle REFUNDED·그 지급 REVOKED 만 하고 지금 cycle·지급·구독은 건드리지 않는다(`ApplyRemoteTransactionsHandlerIT`).
- 한도: 조회가 결과 불명·NotFound 면 `PENDING_APPLY` 로 돌리고 `billing.collection.apply-retry-after`(5분) × 세대 뒤 다시 본다. 세대가 `billing.collection.apply-lookup-limit`(5) 에 닿으면 `QUARANTINED/LOOKUP_EXHAUSTED`. 조회가 거절·「승인 아님」·다른 결제/취소 키를 주면 `QUARANTINED/LOOKUP_MISMATCH`. 둘 다 금전 효과 없이 분류와 같은 방식(root → 시도 잠금, 시도의 `requires_manual_review`, errorCode 는 덮지 않음)으로 격리한다. 조회 도중 죽기를 거듭해 세대가 한도를 넘은 행은 더 묻지 않고 격리한다. 횟수·종결 까닭은 staging 행에 남는다(`claim_generation`·`apply_code`).
- 로그: 행마다 `거래 대사 적용 완료: remoteTransactionId, attemptId, reason, status, applyCode, attempt`(APPLIED 는 INFO, 그 밖은 WARN). 결제 키·카드·PG 오류 원문은 남기지 않는다. 고객 ADMIN 에게 상점 거래를 보여 주는 REST 는 없다.
- 운영 기본(집행 목록 빈 값·결제 행 없음)에서 수집·분류·적용 tick 은 존재 확인 쿼리 한 번으로 끝난다.
- 하네스 R1·R2(`harness/harness.py`, 증거 `evidence/R1-*`·`R2-*`): 앱이 매초 수집(`billing.collection.cron=* * * * * *`)으로 **스스로** 수집한다. 수집이 오늘을 읽지 않아 하네스가 그 주문의 목록 거래 날짜만 어제로 옮긴다(fake `/_admin/backdate`, 결제일자는 그대로). R1 승인 응답 유실 → 조회 2회 500 → 시도 수동 확인 → 대사가 확정(승인 요청 1·승인 효과 1·PAID 지급 1, 행 `EFFECT_APPLIED`). 수동 확인 전에 대사가 먼저 확정하지 않게 그때까지 fake 의 거래 목록을 500 으로 막아 두고 푼다(막힌 동안 `거래 수집 덜 읽음`, 푼 뒤 어제 다 읽음). R2 fake 목록 한 쪽 1건으로 두고 fake 관리 경로로 직접 전액 취소 → 어제를 두 쪽으로 다 읽어 대사가 권한 회수(우리 서버 취소 요청 0·취소 효과 1·활성 PAID 지급 0·ENDED/REFUNDED).

### 반대 방향 — 목록에 없는 우리 승인·환불 (APP-1658)

목록 → 우리 기록은 위 분류·적용이 보고, 이 절은 **우리 기록 → 목록**이다. 우리 SUCCEEDED 승인·환불인데 PG 거래 목록에 짝이 없는 것(PG 가 거래를 빼먹었거나 우리 기록이 틀렸다)을 찾는다. **목록은 발견용이고 확정은 단건 조회로 하며, 목록에 없다는 이유로 우리 기록을 실패·재청구·환불·회수하지 않는다**는 원칙은 그대로다 — 이 절이 하는 일은 확인한 결과를 적고 수동 확인을 세우는 것뿐이다.

- 표(`V20261116_2032`): `billing_list_gap_checks` — 대상(승인 또는 환불) 하나에 한 행(`payment_attempt_id`·`refund_id` 중 하나, 각각 부분 유니크), 근거 날짜(`day`), `outcome`(`FOUND`·`QUARANTINED`)·`reason`·`checked_at`. FK 는 다른 billing 표처럼 RESTRICT 다. **롤링 배포 안전**: 새 표만 더하고 기존 표·열은 건드리지 않는다. 구버전 작업자는 이 표를 모르고 읽지도 않으니 새·구가 함께 돌아도 깨지지 않고, 새 버전이 세운 `requires_manual_review`(기존 열)는 구버전도 이미 같은 가드로 읽는다. 확인은 새 버전의 수집만 한다.
- 언제: 수집(`CollectTransactionsService`)이 한 상점의 날을 모두 읽고 저장한 직후, **이번 회차에 끝까지 읽은 날마다** `CheckListGapsHandler.check` 를 부른다. 덜 읽은 날과 창 밖으로 밀려난(`expired`) 날은 읽지 못했으니 「목록에 없다」를 말할 수 없어 대상이 아니다. 수집의 성공 시각·`day.results` 에는 영향이 없고, 이 단계가 통째로 실패해도 WARN `거래 목록 누락 확인 건너뜀` 으로 삼켜 수집을 막지 않는다(후보 하나의 실패는 WARN `거래 목록 누락 확인 실패`).
- 후보(`findListGapCandidates`): 그 상점의 SUCCEEDED 승인(`approved_at` 이 그 한국 날짜)과 SUCCEEDED 환불(`completed_at` 이 그 한국 날짜) 가운데 ① `billing.collection.list-lag-grace`(기본 6시간)보다 오래됐고 ② 짝인 목록 거래가 저장돼 있지 않고 ③ 아직 확인하지 않은 것. 짝은 날짜가 아니라 **저장된 전체 staging** 에서 찾는다 — 승인은 같은 상점·같은 주문번호의 승인(`DONE`) 행, 환불은 같은 상점에서 `remote_record_key` 가 그 환불의 취소 거래 키인 행이다. 한 날에 안 보이고 이웃 날에 올라온 거래(날 경계, 환불 취소 행이 PG 가 정하는 날 — 나이스페이는 승인일일 수 있다 — 에 오는 경우)는 짝이 있어 후보가 아니거나, 후보가 돼도 조회가 일치로 닫는다. 목록 지연 기준보다 가까운 건은 후보가 아니고 다음 수집이 같은 날을 다시 읽을 때(창 안) 본다.
- 확인(후보마다 TX 밖): 승인은 `findCharge`(첫 전송 시각으로), 환불은 `findCancel`(원 승인의 주문번호·승인 시각·환불 금액으로). 결과 TX 는 root → 대상 순서로 잠근 뒤 확인 기록을 `ON CONFLICT DO NOTHING` 으로 적고, **적었을 때만**(다른 인스턴스가 먼저 적었으면 그쪽이 이미 했다) 격리면 수동 확인을 세운다.

| 조회 결과 | 기록 `outcome` / `reason` |
|---|---|
| 같은 결제 키·같은 금액의 승인 | `FOUND` (목록 누락, 효과 없음) |
| 그 승인이 PG 에서 취소됨 + 우리 환불(진행 중 포함)이 있음 | `FOUND` (그 환불의 결과) |
| 같은 취소 키의 취소 완료 | `FOUND` |
| 못 찾음 | `QUARANTINED` / `LOOKUP_NOT_FOUND` |
| 거절(승인 아님·취소 거절) | `QUARANTINED` / `LOOKUP_REJECTED` |
| 다른 결제 키·취소 키 | `QUARANTINED` / `KEY_MISMATCH` |
| 다른 금액 | `QUARANTINED` / `AMOUNT_MISMATCH` |
| PG 에서 취소됐는데 우리 환불이 없음 | `QUARANTINED` / `CANCELED` |
| 결과 불명(PG 에 닿지 못함) | 적지 않는다 — WARN `거래 목록 누락 확인 보류` 뒤 다음 수집이 다시 본다 |

  통화는 조회 응답이 KRW 금액만 싣고 우리 시도도 KRW 뿐이라 금액 비교로 갈음한다.
- **격리는 그 승인·환불에 `requires_manual_review` 만 세운다**(시도의 errorCode 는 덮지 않는다 — 까닭은 확인 기록이 갖는다). 상태·권한·구독은 그대로이고 PG 로 승인·취소 요청도 보내지 않는다. 그래서 알림은 기존 결제 이상 감시가 그대로 낸다 — 수동 확인 게이지(`billing.manual_review.count`), ERROR `결제 이상 감지: reviewAttemptsCount·reviewRefundsCount`, 운영자 목록의 `ATTEMPT`·`REFUND` 줄. 그 root 의 새 구매·갱신·재개·카드 교체는 기존 수동 확인 가드(`existsUnsettledBySubscriptionId`)가 막는다(해지 예약은 받는다) — 운영자가 PG 관리 화면을 보고 「운영 절차」의 시도·환불 확정 명령(`…/attempts/{id}/resolution`·`…/refunds/{id}/resolution`, 이미 확정된 것은 같은 결과면 수동 확인만 내린다)으로 풀 때까지.
- 지표 `billing.collection.gap.results{outcome=found|quarantined}`(결과 불명은 세지 않는다), 로그 INFO(`FOUND`)·WARN(`QUARANTINED`) `거래 목록 누락 확인 완료: kind, subjectId, workspaceId, day, outcome, reason`.
- **멱등**: 확인 기록이 대상마다 하나이고 후보 질의가 확인한 대상을 뺀다. 같은 날을 다시 읽어도(수집은 매 회차 창 전체를 다시 읽는다) 다시 조회하거나 다시 격리하지 않고, 운영자가 수동 확인을 풀어도 다시 세우지 않는다.
- 한계: 결과 불명은 기록하지 않아 창(어제부터 14일) 안의 다음 수집이 다시 본다. 창 안에서 한 번도 확인하지 못하면 그 대상은 더 보지 않는다 — 수집도 같은 PG 를 읽지 못하는 때라 `덜 읽음`·`날짜 놓침` 이 먼저 알린다. 거래 목록 포트가 없는 상점(꺼진 나이스페이 목록, 목록 어댑터가 없는 PG)은 수집이 건너뛰므로 이 확인도 돌지 않는다.
- 시험: `CheckListGapsHandlerIT`(목록에서 뺀 승인의 일치·`LOOKUP_NOT_FOUND`·`AMOUNT_MISMATCH`·`CANCELED` 격리, 우리 환불이 있는 승인·환불의 일치와 환불 격리, 짝이 있으면 조회하지 않음, 목록 지연 기준, 덜 읽은 날·창 밖의 날, 결과 불명, 재실행 멱등).

### 나이스페이 거래 목록 (2026-11-12)

- **문서에 없는 주소다.** 포스타트 신 API 문서에는 거래 목록이 없는데 샌드박스에 `GET /v1/transactions?date=YYYYMMDD` 가 살아 있다(인증은 승인·조회와 같은 Basic). 그래서 `billing.nicepay.transaction-list` 로 켜고 끈다 — 공통 기본 `false`(로컬·시험·dev), prod 문서 기본 `true`. 꺼진 곳에서는 수집이 나이스페이를 건너뛰고, 응답·조회를 모두 놓친 승인·우리 서버를 거치지 않은 취소는 복구 한도 뒤 수동 확인·사람의 대조로만 잡힌다.
- **운영은 켠 채 시작한다(2026-11-13).** 목록은 발견용이고 확정은 공식 문서에 있는 단건 조회로 한다(`ApplyRemoteTransactionsHandler`) — 목록이 틀린 값을 줘도 그것만으로 환불·권한 회수가 일어나지 않는다. 운영에서 이 주소가 안 되면 그날이 `거래 수집 덜 읽음`(WARN)으로 남고, 창 밖으로 밀리면 `거래 수집 날짜 놓침`(ERROR)이 난다. 그때 `BILLING_NICEPAY_TRANSACTION_LIST=false` 로 끈다. 판매 전에는 결제 행이 없어 수집이 돌지 않으므로 실제 첫 수집은 첫 결제 다음 날 04:00(KST)이다.
- **샌드박스에서 본 응답(2026-11-12)**: 거래가 있는 날 HTTP 200 `resultCode=0000`, `pagination{count, hasMore, nextSequence}`, `transactions[]{sequence, originalTid, tid, orderId, currency, amount, method, useEscrow, transactionStatus, transactionAt}`. 거래가 없는 날 200 `9999`(「조회결과 없음.」)·`pagination.count=0`·`transactions=null`. `date` 가 없으면 200 `U100`·`pagination`·`transactions` null. `limit=100`·`500`·`501`·`1000` 은 오류 없이 받았다(그날 2건이라 상한은 알 수 없다). 다음 쪽은 `startingSequence` 다 — `limit=1` → 1번 줄·`hasMore:true`·`nextSequence:2`, `limit=1&startingSequence=2` → 2번 줄·`hasMore:false`·`nextSequence:0`, `startingSequence=3` → `0000`·줄 없음. 이 인자는 영문 매뉴얼 저장소(`nicepayments/nicepay-manual-eng`)에 베타로만 적혀 있고 `limit` 최대는 500 이라고 한다(정리 `결제-기능-추가/조사/R19-나이스페이-API-전수-목록.md`). 같은 날 단건 조회는 `cancelledTid` 없이 `cancels[].tid` 가 목록의 `tid` 와 같았다.
- **가르기**: `0000` + `hasMore=false` → 다 읽음. `0000` + `hasMore=true` → `startingSequence=nextSequence` 로 다음 쪽을 이어 읽는다. `nextSequence` 가 앞으로 가지 않으면(없음·0·직전 번호 이하) 덜 읽음 `NO_PROGRESS`, 20쪽(1만 건)을 넘기면 덜 읽음 `PAGE_LIMIT`, 중간 쪽이 실패하면 그 까닭으로 덜 읽음(앞 쪽에서 읽은 줄은 넘긴다). `9999` + `count=0` → 그날 거래 없음, 다 읽음. 그 밖의 `resultCode`(그 코드가 까닭)·5xx·시간 초과·해석 불가·`transactions` 모양이 다름·한 줄이라도 필드가 빠짐 → 덜 읽음. 조용히 「거래 없음」으로 만들지 않는다. 요청은 `limit=500` 을 보낸다.
- **포트로 옮기기**: 한 줄은 원거래 하나와 **지금 상태만** 준다(승인과 취소가 따로 오지 않는다). 분류기의 어휘에 맞춰 `paid` → 승인 `DONE` 한 행, `cancelled` → 승인 `DONE` 과 전액 취소 `CANCELED` 두 행이다. 결제 키는 `originalTid`(우리 시도의 `payment_key` 인 승인 tid), 원격 키는 취소 행이 그 줄의 `tid`(단건 조회의 `cancels[].tid`·우리 환불 키와 같다), 승인 행이 `원거래 tid + ":paid"` 다 — 둘이 같은 키를 쓰면 지문 충돌로 격리되기 때문이다. 그래서 `paid` 로 먼저 읽힌 거래가 뒤에 `cancelled` 로 오면 승인 행은 같은 키·같은 지문(아무 일 없음)이고 취소 행이 새로 생긴다. 그 밖의 상태(`ready`·`failed`·`partialCancelled`·`expired`·모르는 값)는 승인·취소로 세지 않고 원문 그대로(원격 키 `tid:상태`) 넘겨 분류가 `UNSUPPORTED_STATUS` 로 격리하며, 어댑터가 WARN `나이스페이 거래 조회 모르는 상태: status, count` 를 남긴다.
- **한계**: (1) 다음 쪽 인자 `startingSequence` 는 베타 문서에만 있다 — 샌드박스에서 두 쪽 이어 읽기를 확인했다(2026-11-12, 쪽 크기 1로 2건 → 2쪽 다 읽음). 하루 1만 건을 넘거나 번호가 앞으로 가지 않으면 그날은 덜 읽음으로 남고, 창 밖으로 밀리면 `거래 수집 날짜 놓침` ERROR 다. (2) `transactionAt` 은 날짜만 채워져 있어(시각 00:00:00) `occurred_at` 은 그날 0시(KST)다. (3) 목록 `date` 는 승인일 기준이고 취소된 줄의 `transactionAt` 은 취소일로 바뀐다(2026-11-18 샌드박스: 11-13 승인을 11-18 에 취소하면 `date=20261113` 에만 `cancelled`·`transactionAt=2026-11-18` 로 오고 11-18 목록에는 없다). 그래서 펼친 승인 행은 조회한 날, 취소 행은 `transactionAt` 을 시각으로 써 날을 넘긴 취소에도 승인 행의 지문이 그대로다(APP-1684 전에는 승인 행이 `FINGERPRINT_CONFLICT` 로 격리됐다). 자정 근처 거래에서 `date` 가 승인일이 아니라 주문일(요청 날짜)이면 조회한 날과 승인일이 하루 어긋나고, APP-1684 배포 전에 `transactionAt` 날짜로 저장된 승인 행 가운데 조회한 날과 다른 것은 배포 뒤 첫 재수집에서 한 번 지문 충돌로 격리될 수 있다 — 배포 뒤 `FINGERPRINT_CONFLICT` 격리 건수를 본다. 샌드박스는 한 달 전 날짜도 거절하지 않고 `9999`(조회결과 없음)로 답했지만, 보관 기간 밖이라 빈 것인지는 가르지 못한다. 부분 취소는 원문 상태로 격리될 뿐 금액을 해석하지 않는다. (4) **운영에서 되는지 확인하지 않았다**(운영 주소는 부르지 않았다).
- **켠 뒤 확인할 일**: 첫 결제 다음 날 04:00(KST) 첫 수집 뒤 `거래 수집 완료`/`거래 수집 덜 읽음`(`reason=`) 로그를 본다. 응답 모양(키 이름·`9999`·`hasMore`·`startingSequence` 이어 읽기·`limit` 상한·취소 줄의 `tid`)이 위와 맞는지, 빌링 결제 건이 목록에 들어오는지 본다. 나이스페이에 이 주소의 지원 여부(정식 API 인지, `startingSequence` 가 정식인지, 취소 줄의 `transactionAt`)를 묻는다. 어긋나면 `BILLING_NICEPAY_TRANSACTION_LIST=false`.
- 시험: `NicepayBillingProviderIT`(MockWebServer — 두 건 옮기기·거래 없는 날·`hasMore`·오류 코드·5xx·시간 초과·해석 불가·모르는 상태·다른 상점·설정을 끄면 빈 없음, 요청 경로·쿼리·인증 헤더 단언). 샌드박스 읽기는 저장소 밖 일회성 시험으로 했다(오늘 2줄 → 4행 다 읽음, 주문번호 `hm…`, 어제 거래 없음·다 읽음). 수집 → 분류 → 반영도 실제 목록으로 한 번 끝까지 돌렸다(2026-11-12, `evidence/nicepay-reconciliation-sandbox-2026-11-12.md` — 서버 전체 컨텍스트 + 실제 `NicepayBillingProvider`, 시계 11-13 KST): 결과 불명 시도 ↔ 샌드박스 승인 → `findCharge` 로 SUCCEEDED·PAID 지급·ACTIVE(승인 재전송 0), 그 뒤 샌드박스에서 직접 전액 취소 → `findCancel` 로 RECONCILIATION 환불·지급 회수·`ENDED/REFUNDED`(취소 요청 0), 우리에게 없는 거래 4행 → `UNMATCHED` 격리(변화 없음), 둘째 쪽을 막은 날 → 덜 읽음·`read_at` NULL·시도 그대로, 다음 회차에 다시 읽어 반영.

### 남은 한계

- **나이스페이 거래 대사는 운영에서만 기본으로 켜져 있다**(위 「나이스페이 거래 목록」 — 문서에 없는 주소, 운영 미확인). 로컬·시험·dev 에서는 꺼져 있어 대사는 fake PG 에서만 돈다. 샌드박스 목록으로는 수집 → 분류 → 반영을 한 번 끝까지 돌렸다(`evidence/nicepay-reconciliation-sandbox-2026-11-12.md`) — 날을 넘긴 취소는 2026-11-18 에 목록 모양만 확인했고(위 「한계」 (3)), 부분 취소 등 다른 상태의 실제 줄, 하루 500건 넘는 쪽 넘기기는 보지 못했다.
- **거래가 난 날이 창(어제부터 14일)을 지난 뒤에 PG 목록에 오면 못 본다.** 승인일이 창을 지난 결제의 취소도 같다. 어떤 날을 창 동안 한 번도 다 읽지 못하면 그날은 `expired`·`거래 수집 날짜 놓침` ERROR 로 알리고 더 읽지 않는다 — 그날 거래는 사람이 PG 관리 화면과 맞춘다. 수집이 아예 돌지 않은 날(인스턴스가 창 넘게 없거나 그 상점의 목록 포트가 없음)은 기록이 없어 이 알림에 들지 않는다 — tick 하트비트(`billing.tick.runs{tick=collect}`)로 본다. 수집이 오늘을 읽지 않으므로 응답·조회를 모두 놓친 결제는 빨라야 다음 날 수집에서 찾는다. PG 가 거래를 빼먹은 것은 반대 방향 확인(「반대 방향」)이 우리 SUCCEEDED 승인·환불에 한해 찾는다. 우리 기록에도 목록에도 없는 거래는 어느 쪽도 알지 못한다.
- 「하루 한 번」은 인스턴스마다 기동 시각 기준이다(정확히 맞추려는 잠금·실행 기록이 없다). 인스턴스가 N 이면 하루 N 번 읽는다.
- 일반 복구는 수동 확인을 세운 뒤에도 backoff 로 조회를 계속한다. 대사와 복구가 같은 시도를 함께 확정하려 하면 root 잠금이 줄을 세우고 뒤에 온 쪽은 무효과다(효과 하나).
- 대사(또는 일반 복구)가 승인을 확정하면 복구 한도가 세운 시도의 `requires_manual_review` 를 내린다(APP-1582, 「PG 포트」의 재전송 판정 참고). 모순으로 격리된 원격 거래가 이어진 시도는 사람이 풀 때까지 남는다.
- 부분 취소·금액 모순·미매칭은 자동 적용하지 않는다. 사람이 PG 관리 화면과 맞춰 본다. 목록에 없다는 이유로 우리 기록의 상태를 바꾸지는 않는다 — 「목록에 없는 내부 완료 건」은 반대 방향 확인(APP-1658)이 단건 조회로 확인해 수동 확인만 세운다.
- 수집 중 SIGKILL 하네스 시나리오는 없다(다음 회차가 처음부터 다시 읽으므로 잃을 진행 상태가 없다).

## 기동 검사 (2026-11-12)

여는 날의 사고를 기동에서 막는다. 나이스페이 어댑터(`billing.nicepay.client-key` 가 있을 때만 생긴다)의 `init` 이 본다.

| 검사 | 막는 사고 |
|---|---|
| `billing.secret.key`·`salt` 가 비면 기동 실패 | PG 가 빌링키를 발급한 뒤 암호화에서 실패해 키를 잃는다 |
| prod 프로필에서 `billing.enforced-workspace-ids=*` 인데 `billing.nicepay.mode=TEST` 면 기동 실패 | 샌드박스 키로 청구 없이 모든 공간에 Pro 가 열린다. 공간 몇 개만 연 TEST(심사용 부분 개방)는 뜬다 |
| (기존) `billing.fake.enabled=true` 가 prod 프로필이면 기동 실패(`FakePgBillingProvider`) | 가짜 승인이 운영에 들어간다 |
| (2026-11-13, `BillingProperties`) `billing.unknown-recheck` 가 0·음수, `billing.unknown-alert-after` 가 그보다 짧으면 기동 실패 | 결과 불명 조회가 쉬지 않고 돌거나, 수동 확인이 첫 조회보다 먼저 선다 |
| (2026-11-14, 2026-11-19 APP-1687 에서 바꿈, `BillingProperties`) `0 < billing.charge-fast-lookup-interval < billing.net-cancel-after < unknown-recheck × 3` 이 아니거나 `net-cancel-after` 가 `net-cancel-window` 이상이면 기동 실패 | 조회 일정이 거꾸로 가거나, 망취소·갱신 재전송 시각이 분 단위 조회 뒤로 밀리거나, 망취소가 한 번도 불리지 않는다 |

리스(`billing.lease`)와 PG 호출 시한은 기동에서 견주지 않는다. 리스 초과는 중복 조회·취소 호출과 복구 지연을 만들 수 있고, 확정 결과는 잠금과 상태별 멱등 반영으로 한 번만 효과를 낸다.

발급 결과 반영 TX 가 실패하면(롤백) 전역 예외 처리기의 ERROR `요청 처리 실패: `(스택, `uri` 에 setupId)가 남는다 — 따로 줄을 더하지 않았다.

## 제품 사건 (PostHog, 2026-11-12)

결제 페이지는 분석 스크립트를 싣지 않아 깔때기 뒤쪽을 서버가 낸다(`ProductEventName`, `ProductEvents.record` — 커밋 뒤 발행, 시험 공간 거름). 사람(`distinct_id`)은 카드를 낸 ADMIN·결제자, `workspace_id` 는 공간. 카드 값·빌링키·주문번호·PG 거래 id·이메일·이름은 싣지 않는다. web 의 화면 사건(`billing_card_setup_resulted` 등)과 이름이 겹치지 않는다.

| 사건 | 속성 | 언제(한 번 규칙) |
|---|---|---|
| `billing_card_submitted` | `purpose` = `purchase`·`replace` | 카드 제출이 발급을 시작할 때(선점 TX). 시도 상한·진행 중으로 막힌 제출은 없다(그것은 `billing_card_rejected`) |
| `billing_card_rejected` | `purpose` = `purchase`·`replace`, `reason` = `rate_limited`(제출 시도 상한)·`in_progress`(미정산 승인·환불)·`state_changed`(열린 구매 회차 조건 변경) | 카드 제출이 PG 에 가기 전에 거절될 때 — 거절 하나에 한 번. 예외가 선점 TX 를 되돌리므로 `ProductEvents.recordEvenIfRolledBack`(TX 가 끝난 뒤, 롤백이어도 발행)으로 남긴다. 요청 형식 오류(400)는 세지 않는다 |
| `billing_payment_approved` | `kind` = `purchase`·`renewal`, `amount_krw` | `결제 승인 반영 완료` 줄과 같은 자리 — 결제 하나에 한 번 |
| `billing_payment_declined` | `kind` = `purchase`·`renewal`, `reason` = `card`(PG 확정 거절, 빌링키 없음 밖)·`key_missing`(PG 가 빌링키 없음·삭제로 답함)·`no_method`(묶을 수단이 없어 보내지 않고 닫음)·`operator`(운영자 미승인 확정)·`not_found`(첫 구매 망취소가 「없음」, 2026-11-14) | `결제 거절 반영 완료` 줄과 같은 자리 — 시도 하나에 한 번. 결과 불명·미전송·청구 중단은 없다. 금액은 싣지 않는다(돈이 움직이지 않았고 PG 코드·메시지도 싣지 않는다) |
| `billing_payment_refunded` | `origin` = `operator`·`reconciliation`·`compensation`, `amount_krw` | `결제 환불 반영 완료` 줄과 같은 자리 — 환불 하나에 한 번 |
| `billing_subscription_ended` | `reason` = `canceled`·`policy_changed`·`no_method`·`renewal_overdue`(기간 만료)·`unpaid`(갱신 확정 거절 뒤 미납 유예 끝)·`canceled`(미납 중 해지 포함)·`refunded`(환불) | root 가 ENDED 가 되는 세 자리(`결제 구독 기간 종료 완료`·`결제 구독 미납 종료 완료`·`결제 환불 반영 완료 … rootEnded=true`) |

## 닫힌 채 배포 (2026-11-12)

전부 구현된 채 운영에 올리되 실제 결제가 일어나지 않게 플래그를 닫아 둔다.

- **넣지 않는 값**: `BILLING_ENFORCED_WORKSPACE_IDS`(집행 목록, 비면 결제 기능 꺼짐), `BILLING_NICEPAY_CLIENT_KEY`·`BILLING_NICEPAY_SECRET_KEY`(비면 어댑터가 없다), `BILLING_DEFAULT_PROVIDER`(prod 기본 NICEPAY 그대로), `BILLING_FAKE_ENABLED`(prod 에서 켜면 기동 실패), `BILLING_NICEPAY_TRANSACTION_LIST`(prod 기본 `true` 그대로 — 운영 주소가 안 되면 그때 `false`).
- **미리 넣어도 되는 값**: `BILLING_SECRET_KEY`·`BILLING_SECRET_SALT`(빌링키 암호화 — 나이스페이를 켤 때는 필수. 키 버전 설정은 쓰지 않아 APP-1582 에서 지웠다 — 키를 돌리려면 그때 버전 열과 복호화 분기를 함께 만든다). 운영자 환불·수동 확정은 서비스 운영자(`OPERATOR_EMAILS`, 기본 `team.minswon@gmail.com`)가 한다(APP-1615).
- **결제 마이그레이션은 하나다**(APP-1582): 이 브랜치의 결제 마이그레이션 16개를 `V20261112_2219__billing_schema.sql` 하나로 합쳤다(어느 공유 DB 에도 적용된 적이 없었다). 옛 번호를 적용한 로컬·하네스 DB 는 「적용된 버전이 사라졌다」로 기동이 실패하니 새로 만든다 — 하네스는 실행마다 새 컨테이너라 그대로 되고, `local-run.md` 의 버리는 컨테이너는 `docker rm -f pro75-smoke-pg` 뒤 다시 띄우며, 팀 로컬 DB(`deploy/db/postgres`)에 이 브랜치를 붙인 적이 있으면 그 DB 를 지우고 다시 만든다.
- **올린 뒤 닫혀 있음을 보는 법**: 요금제 조회 `GET /v1/workspaces/{id}/billing` 이 `enforced:false`, 등록 생성(purpose=PURCHASE)이 403 `BILLING_NOT_AVAILABLE`, 사용량 조회가 `enforced:false`, `billing_subscriptions` 0행, 결제 tick 로그(`결제 실행 tick 완료`·`결제 복구 tick 완료`·`결제 갱신 tick 완료`) 없음(worker 는 존재 확인 한 번으로 끝난다).
- **심사용 부분 개방**: 집행 목록에 공간 하나 + 나이스페이 키 + `BILLING_NICEPAY_MODE=TEST`(+ 암호화 키). 그 공간만 판매 가능이 되고 샌드박스라 청구가 없다(`testPaymentNotice=SIMULATED_NO_CHARGE`). **TEST 로 만든 구독은 LIVE 로 바꾸기 전에 해지·환불로 끝낸다** — LIVE 로 바꾸면 TEST 계약(scope)의 갱신 승인·환불·빌링키 삭제를 어댑터가 보내지 않고 결과 불명으로 두어(`나이스페이 호출 생략: reason=SCOPE_MISMATCH`) 수동 확인으로 쌓인다. 판매 개시는 `MODE=LIVE` 로 바꾼 뒤 목록을 `*` 로(prod 에서 `*`+TEST 는 기동 실패).
- **전체 공개(2026-11-14, 사용자 결정 「지금 전체 공개」)**: `BILLING_ENFORCED_WORKSPACE_IDS=*`. 이 설정으로 배포한 때부터 모든 공간에서 구매가 열리고 Free 월 한도(1,200분)가 집행된다. 한도는 과거 녹음을 세지 않는다 — 공개 뒤 처음 녹음을 시작할 때 그 달의 Free 지급과 사용량 기간이 0 에서 생긴다(`RecordingUsageHandler.prepare`). 공개 전에 시작해 사용 기록이 없는 녹음은 정산에서 건너뛴다(`settle`). 공개 시점에 남아 있던 것: 통신판매업 신고번호 미기재, 카드사 심사 미완(승인은 되고 정산은 계약 절차 뒤), 운영자 목록(`BILLING_OPERATOR_USER_IDS`) 비어 있음(APP-1615 뒤로는 서비스 운영자 `operator.emails` 기본값이 운영자다), 미승인으로 닫은 뒤 드러난 승인의 자동 환불 없음, 결과를 모르는 갱신의 Pro 상한 없음.
- **운영 키로 한 공간 열기(2026-11-14, APP-1600)**: `deploy/ecs/taskdef.json` 에 비밀값 넷(금고 묶음 `heymoa/server/prod` 의 `BILLING_NICEPAY_CLIENT_KEY`·`BILLING_NICEPAY_SECRET_KEY`·`BILLING_SECRET_KEY`·`BILLING_SECRET_SALT`)과 `BILLING_NICEPAY_MODE=LIVE`, `BILLING_ENFORCED_WORKSPACE_IDS=0R1Q3TMN6P4QY`(운영 검증 공간)를 적었다. **이 설정으로 배포한 때부터 그 공간에서만 실제 결제가 된다**(다른 공간은 닫힌 그대로다). 위 「심사용 부분 개방」의 `MODE=TEST` 는 쓰지 않는다 — 운영 키를 받았고 실제 결제를 확인하려는 것이다. 운영자 목록(`BILLING_OPERATOR_USER_IDS`)은 비워 두었다(APP-1615 에서 이 설정을 지웠고, 이제 서비스 운영자 `operator.emails` 기본값 계정이 환불·수동 확정 명령을 부른다). 금고에 그 이름의 값이 없으면 새 태스크가 뜨지 못한다(롤링이라 옛 태스크는 계속 돈다). 집행 목록을 `*` 로 열지 않는다 — 모든 무료 공간에 월 한도가 켜지고 모든 공간에서 구매가 열린다.

## 지표와 알림용 로그 (APP-1575)

지표는 `BillingMetrics`(core, `Metrics.globalRegistry` → OTel 브릿지)가 낸다. 태그는 값의 종류가 적은 것만이고 공간·시도 id·금액은 태그에 싣지 않는다. 결과 카운터는 결과 TX 가 커밋된 뒤에 센다(롤백 뒤 다시 반영해도 한 번).

| 지표 | 종류 | 태그 | 뜻 |
|---|---|---|---|
| `billing.charge.results` | 카운터 | `outcome` = `approved`·`declined`·`unknown` | 승인 결과 handler 가 반영한 전이. 같은 사실의 재반영·모순 격리는 세지 않는다. 대사가 확정한 승인도 같은 handler 를 지나 센다 |
| `billing.refund.results` | 카운터 | `outcome` = `succeeded`·`rejected`·`unknown` | 환불 결과 반영. `succeeded` 는 `settleMoney` 에서 세어 대사(RECONCILIATION) 환불도 들어간다 |
| `billing.unknown.count` | 게이지 | `kind` = `attempt`·`refund` | 상태가 UNKNOWN 인 승인 시도·환불 수 |
| `billing.unknown.oldest_age_seconds` | 게이지 | 없음 | UNKNOWN 승인·환불 중 가장 이른 첫 전송(`first_dispatched_at`, 없으면 `created_at`) 뒤 경과 초. 없으면 0 |
| `billing.manual_review.count` | 게이지 | `kind` = `attempt`·`refund`·`key_deletion` | 수동 확인 플래그가 선 승인·환불, 삭제 수동 확인 수단 |
| `billing.collection.day.results` | 카운터 | `outcome` = `complete`·`incomplete`·`expired` | 거래 수집이 날 하나를 읽을 때마다 `complete`(그날 전부) 또는 `incomplete`(덜 읽음 — 다음 수집이 다시 읽는다) 하나. `expired` 는 한 번도 다 읽지 못한 날이 읽는 창 밖으로 밀려나 더 읽지 않게 된 것(같은 날 ERROR `거래 수집 날짜 놓침`) |
| `billing.net_cancel.results` | 카운터 | `outcome` = `canceled`·`already_canceled`·`not_found`·`unknown` | (APP-1687) 첫 구매 망취소의 답마다 하나(「첫 구매 망취소」). 세대가 바뀌어 보내지 않은 것은 세지 않는다 |
| `billing.collection.gap.results` | 카운터 | `outcome` = `found`·`quarantined` | (APP-1658) 반대 방향 확인이 후보(목록에 짝이 없는 우리 SUCCEEDED 승인·환불) 하나를 닫을 때마다 하나. `found` 는 목록에는 없지만 단건 조회가 같은 사실을 확인한 것(목록 누락), `quarantined` 는 수동 확인을 세운 것(같은 때 수동 확인 게이지가 오른다). 결과 불명으로 적지 못한 후보는 세지 않는다 |
| `billing.tick.runs` | 카운터 | `tick` = `execute`·`recover`·`charge_recover`(APP-1687)·`renew`·`collect`·`apply`·`watch`, `outcome` = `success`·`failure` | tick 이 한 번 돌 때마다 하나. 건수 0 인 tick 은 로그가 없으니 이것이 하트비트다 |
| `billing.watch.last_success_seconds` | 게이지 | 없음(인스턴스별 계열) | (2026-11-13) 결제 이상 감시가 **끝까지 성공한** 마지막 시각(epoch 초). 중간에 실패하면 옮기지 않고, 0 건이어도 성공이면 옮긴다. 기동 뒤 한 번도 성공하지 않았으면 NaN |
| `billing.collection.last_success_seconds` | 게이지 | 없음(인스턴스별 계열) | (2026-11-13) 거래 수집이 읽은 상점의 모든 날을 다 읽고 끝난 마지막 시각(epoch 초). 덜 읽은 날이 하나라도 있거나 **읽은 날이 하나도 없으면**(결제 행이 없거나 모든 상점이 건너뜀, APP-1626) 옮기지 않는다. 처음엔 NaN |

- 게이지는 결제 이상 감시(`WatchBillingHandler`)가 감시 tick 에서 도는 집계 SQL 하나(`BillingWatchRepositoryImpl`)에 부분 질의 셋을 더해 센 값을 들고 있다가 내보낸다. 내보내기 스레드는 DB 를 부르지 않고, 집행 목록도 결제 행도 없으면(운영 기본) 감시가 돌지 않아 게이지는 0 이다. 값은 감시 간격(30초)만큼 늦다. 결과 불명 건수·경과는 ERROR `결제 이상 감지` 의 건수와 반복 억제에 들지 않는다(경과가 tick 마다 달라 억제를 깨므로 — 밀린 불명은 이미 `stalled…Count` 로 센다).
- 알림이 읽을 `WARN` 문구(정본은 `harness/rules/logging.md` 「운영 대시보드·알림이 의존하는 로그」): `결제 승인 결과 불명: `(`manualReview=true` 가 수동 확인으로 넘어간 것, 결과 반영의 줄은 처음 결과 불명이 될 때 한 번), `결제 승인 자동 확인 종료: `(첫 전송 1시간 뒤에도 확정되지 않아 자동 조회를 멈춤, APP-1687), `결제 결과 모순 격리: `, `결제 환불 거절 격리: `, `결제 환불 결과 불명: `, `결제 환불 결과 모순 격리: `, `결제 카드 발급 복구 중단: `, `결제 이중 승인 의심: `(결과 반영의 `APPROVAL_MISMATCH` — 이미 SUCCEEDED 인 시도에 다른 결제 키의 승인, 대사 분류의 `KEY_MISMATCH` — 같은 주문의 DONE 거래가 우리 SUCCEEDED 와 다른 결제 키). 승인·환불 줄은 `workspaceId`·`attemptId`·`orderId`(환불은 `refundId` 도)를 같은 줄에 싣고, 결과 TX 는 `withLogContext(workspaceId)` 로 감싸 그 안의 줄이 MDC 로도 공간에 묶인다. 이 WARN 줄에는 금액·카드·이메일·빌링키·결제키를 싣지 않는다(금액은 아래 성공 줄에만 싣는다).
- 식 예시 — 「결과 불명이 10분 넘게 남으면」: `max(billing_unknown_oldest_age_seconds) > 600`. 「tick 이 5분 동안 안 돈다」: `sum(increase(billing_tick_runs_total{tick="recover"}[5m])) == 0`「한 번도 다 읽지 못한 거래 날이 밀려났다」: `sum(increase(billing_collection_day_results_total{outcome="expired"}[1d])) > 0`, 「거래 수집이 이틀째 아무 날도 다 읽지 못한다」: `sum(increase(billing_collection_day_results_total{outcome="complete"}[2d])) == 0` (Prometheus 이름은 내보내기 규칙에 따라 접미가 붙는다 — 배포 뒤 실제 이름을 확인한다).
- **감시·수집이 살아 있는가**(2026-11-13): 합계로 보면 한 인스턴스의 정지가 숨으므로 **인스턴스별 오래됨**과 **시계열 없음**을 같이 본다. 감시 「인스턴스별 오래됨」: `time() - billing_watch_last_success_seconds > 120`(인스턴스마다, 감시 주기 30초의 네 배). 「시계열 없음」: `absent(billing_watch_last_success_seconds)` 는 모든 인스턴스가 사라졌을 때만 울린다 — **한 인스턴스만 사라진 것은 기대 인스턴스 수와 비교해야 잡힌다**(`count(billing_watch_last_success_seconds) < 기대 수`). 수집 「36시간 넘게 성공 없음」: `time() - billing_collection_last_success_seconds > 129600` — 수집은 하루 한 번(04:00)이라 한 번 건너뛰고 다음 회차도 실패하면 울린다. 덜 읽은 날이 창(어제부터 14일) 밖으로 밀리기 훨씬 전에 사람이 알게 하는 기준이다. **결제가 꺼진 환경**(집행 목록도 결제 행도 없음)에서는 감시·수집이 돌지 않아 두 게이지가 NaN 이고 식이 울리지 않는다. 켜진 채 기동부터 한 번도 성공하지 못한 인스턴스도 NaN 이라 오래됨 식에 안 걸린다 — `increase(billing_tick_runs_total{tick="watch",outcome="failure"}[5m]) > 0` 로 잡는다. NaN 이 내보내기에서 어떻게 보이는지는 배포 뒤 확인한다.
- 결제가 일어났음을 알리는 `INFO` 성공 줄 넷(정본은 같은 logging 표). 같은 사건에 줄을 더 만들지 않고 기존 상태 전이 줄을 알림용으로 쓴다. 식별자는 TSID, 금액은 가격(원)이라 싣는다. 카드·이메일·이름·빌링키·결제키·영수증 주소는 싣지 않는다.
  - `결제 승인 반영 완료: workspaceId, userId, attemptId, cycleId, kind, amountKrw, periodEnd` — `userId` 는 그 시도의 결제 수단을 등록한 결제자, `kind` 는 `PURCHASE`(첫 구매)·`RENEWAL`(갱신). 승인을 처음 반영할 때만 지나므로 승인 응답·복구 조회·대사·운영자 확정 어느 길로 확정돼도 결제 하나에 한 줄이다(이미 SUCCEEDED 면 반영하지 않는다). 권한을 줄 수 없어 보상 환불로 간 승인은 이 줄 대신 WARN `결제 승인 권한 반영 보류` 다.
  - `결제 환불 반영 완료: workspaceId, subscriptionId, refundId, attemptId, orderId, origin, amountKrw, grantRevoked, rootEnded` — `origin` 은 `OPERATOR`·`RECONCILIATION`·`COMPENSATION`. `rootEnded=true` 면 이 환불로 구독이 끝났다(ENDED/REFUNDED).
  - `결제 구독 해지 예약 완료: workspaceId, userId, subscriptionId, periodEnd` — `userId` 는 해지를 건 사람.
  - `결제 구독 기간 종료 완료: workspaceId, subscriptionId, reason` — 기간 끝 종료(ENDED/EXPIRED). `reason` = `canceled`(해지 예약, 결제자 이탈·강등·공간 삭제로 청구가 멈춘 것 포함), `policy_changed`(상품 버전 변경), `no_method`(같은 계약의 살아 있는 카드 없음), `renewal_overdue`(갱신 기한 초과, 앞에 WARN `결제 갱신 기한 초과 종료: workspaceId, subscriptionId, overdueSeconds`). 확정 거절은 `결제 거절 회차 반영 완료: workspaceId, subscriptionId, cycleId, kind, attemptId, pastDueEndsAt`(갱신이면 `pastDueEndsAt` 이 미납 유예의 끝), 미납 유예 끝·미납 중 해지 종료는 `결제 구독 미납 종료 완료: workspaceId, subscriptionId, reason`(`unpaid`·`canceled`, APP-1623), 자동 재시도는 `결제 갱신 자동 재시도 예약 완료: workspaceId, subscriptionId, cycleId, attempt, runAt`·`결제 갱신 자동 재시도 예약 실행 완료: workspaceId, subscriptionId, cycleId, attemptId, attempt`·`결제 갱신 자동 재시도 건너뜀: workspaceId, subscriptionId, reason`(APP-1629), 환불 종료는 위 환불 줄의 `rootEnded=true` 가 알린다.

### 배포 때 만들 Grafana 알림 규칙

규칙은 배포 때 사람이 만든다(여기서 만들지 않았다). 문구·키를 바꾸면 이 표와 logging 표를 같이 고친다. LogQL 은 앱 로그 스트림 선택자 뒤에 붙인다.

| 규칙 이름 | LogQL 거름 | Slack 메시지에 뽑을 키 | 울리는 조건 |
|---|---|---|---|
| `heymoa 결제 완료` | `\|= "결제 승인 반영 완료: "` | `workspaceId`·`userId`·`kind`·`amountKrw`·`periodEnd` | 줄마다(결제 하나에 한 번) |
| `heymoa 결제 환불` | `\|= "결제 환불 반영 완료: "` | `workspaceId`·`refundId`·`origin`·`amountKrw`·`rootEnded` | 줄마다 |
| `heymoa 구독 해지 예약` | `\|= "결제 구독 해지 예약 완료: "` | `workspaceId`·`userId`·`periodEnd` | 줄마다 |
| `heymoa 구독 종료` | `\|~ "결제 구독 기간 종료 완료: \|결제 구독 미납 종료 완료: "` | `workspaceId`·`reason`(기간 끝 종료·미납 종료) | 줄마다 |
| `heymoa 결제 WARN` | `\|~ "결제 승인 결과 불명: .*manualReview=true\|결제 승인 자동 확인 종료: \|결제 결과 모순 격리: \|결제 환불 거절 격리: \|결제 환불 결과 불명: \|결제 환불 결과 모순 격리: \|결제 카드 발급 결과 불명: \|결제 이중 승인 의심: "` | `workspaceId`·`attemptId`·`orderId`·`refundId`·`setupId`·`reason` | 줄마다 |
| `heymoa 결제 복구 정지` | 지표 `sum(increase(billing_tick_runs_total{tick="recover"}[5m])) == 0` 또는 `sum(increase(billing_tick_runs_total{tick="charge_recover"}[5m])) == 0` | — | 5분 동안 복구 tick 또는 승인 복구 tick 0회 |
| `heymoa 결제 결과 불명 지연` | 지표 `max(billing_unknown_oldest_age_seconds) > 600` | — | 결과 불명 최고령이 10분 초과 |
| `heymoa 결제 감시 정지` | 지표 `time() - billing_watch_last_success_seconds > 120`(인스턴스별) 또는 `increase(billing_tick_runs_total{tick="watch",outcome="failure"}[5m]) > 0` | 인스턴스 | 한 인스턴스의 감시가 2분 넘게 성공하지 않음 |
| `heymoa 결제 감시 지표 없음` | 지표 `count(billing_watch_last_success_seconds) < 기대 인스턴스 수`(결제를 켠 환경만) | — | 감시 계열이 사라진 인스턴스가 있음 |
| `heymoa 거래 수집 정지` | 지표 `time() - billing_collection_last_success_seconds > 129600`(인스턴스별, 결제를 켠 환경만) | 인스턴스 | 거래 수집이 36시간 넘게 모든 날을 다 읽지 못함 |

`결제 이상 감지: `(ERROR)와 `거래 수집 날짜 놓침: `(ERROR)은 기존 규칙 `heymoa error logs` 가 받으므로 새 규칙을 만들지 않는다. 지표 이름의 접미는 배포 뒤 실제 이름으로 확인한다.
- 남은 것: PG 호출 경계 줄(`결제 PG 호출 …`)은 결과 TX 밖이라 `workspaceId` MDC 가 없다(`orderId` 로 잇는다). 등록 → 승인은 `결제 첫 승인 예약 완료`(setupId·attemptId), 승인 → 환불은 환불 줄의 `attemptId` 로 잇는다.
