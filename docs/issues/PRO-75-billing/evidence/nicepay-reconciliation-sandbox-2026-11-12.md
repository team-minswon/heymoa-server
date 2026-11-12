# 나이스페이 샌드박스 거래 대사 끝에서 끝 확인 (2026-11-12, `8e771034`, APP-1561)

거래 대사(수집 → 분류 → 반영)를 나이스페이 TEST 상점 샌드박스(`https://sandbox-api.nicepay.co.kr`)의 **실제 거래 목록**으로 한 번 돌렸습니다.
운영 주소(`api.nicepay.co.kr`·`data.nicepay.co.kr`)는 부르지 않았습니다 — 호출마다 호스트가 샌드박스인지 확인하고 아니면 멈추게 했습니다.
실행 23:21 KST, 시험 1건 통과(약 21초). 결과는 결과 xml 의 출력 줄에서 옮겼습니다.

## 구성

- 서버 전체 컨텍스트 IT(`AbstractIntegrationTest`, Testcontainers PostgreSQL·Valkey) 하나를 저장소 밖에 두고 돌렸습니다. 실제 외부를 부르므로 저장소 시험에 넣지 않습니다(rule `testing`).
  재현: `/private/tmp/claude-501/-Users-kms--claude-spares-spare-R98ZAp/5d85dfb0-0410-4ab1-b7c6-902807ef60e4/scratchpad/nicepay-recon/NicepaySandboxReconciliationIT.kt` 를
  `src/test/kotlin/com/heymoa/billing/application/` 에 넣고 `./gradlew :test --tests 'com.heymoa.billing.application.NicepaySandboxReconciliationIT'`. 키는 `~/.heymoa/nicepay-sandbox.env` 에서 읽고 출력하지 않습니다.
- **대사 쪽은 실제 코드 그대로**: `CollectTransactionsService`·`RunTransactionCollectionTickService`·`ClassifyRemoteTransactionsHandler`·`ApplyRemoteTransactionsHandler`·`ApplyChargeResultHandler`·`ApplyRefundResultHandler`. PG 는 실제 `NicepayBillingProvider`(쪽 크기 1)입니다.
- **우리 기록은 실제 구매 흐름이 만들었습니다**(등록 → 카드 제출 → 실행 tick, 시험 PG 대역이 승인 응답을 잃게 함 → 시도 `UNKNOWN`). 대역의 상점(`FAKE/TEST/scripted-mid`)으로 기록이 생겨, 대사에 넘기는 목록 포트와 결제 포트를 그 상점 이름으로 감싸 실제 나이스페이 어댑터에 넘겼습니다(요청 scope 만 나이스페이 상점으로 바꿔 부름). 그래서 로그의 `provider=FAKE` 는 이 이름표입니다. 감싼 결제 포트는 조회(`findCharge`·`findCancel`)만 통과시키고 승인·취소·발급·삭제는 예외를 던지게 했습니다 — **대사가 PG 변경 요청을 한 번도 보내지 않았습니다**(예외 없음).
- 시계: `Clock.fixed(2026-11-13T09:00 KST)` 를 수집·tick 에 넣어 어제(11-12)·11-11·11-10 을 읽게 했습니다. 실행 tick·복구 tick 은 실제 시계입니다.
- 샌드박스에 「승인만 되고 취소되지 않은」 거래를 새로 만들었습니다: 시험 카드 fixture(`BillingScenario.card()`)로 빌키 발급 → **우리 결과 불명 시도와 같은 주문번호·같은 금액(24,900)** 으로 빌키 승인. 끝에 PG 쪽에서 직접 취소(우리 환불 흐름 밖, (나) 의 입력)하고 빌키를 삭제했습니다.

## 샌드박스 2026-11-12 목록

시작 때 앞선 시험의 거래 2건(둘 다 `cancelled`, 주문 …8859·…2525)이 있었고, 새 승인(주문 …0478, tid …2063)으로 3건이 됐습니다. 쪽 크기 1이라 다 읽는 데 3쪽입니다. 11-11·11-10 은 `9999`·`count=0`(거래 없음, 다 읽음).

## 경우별 전·후

| 경우 | 입력 | 전 | 후 | 계약 규칙과 |
|---|---|---|---|---|
| (라) 덜 읽은 날 | 둘째 쪽 요청을 로컬에서 막음(샌드박스로 안 나감) | 시도 `UNKNOWN`, 구독 FREE | 11-12 `Incomplete(CONNECTION)`·1쪽 1줄(옛 취소 거래 → 2행) 저장, 날짜 기록 `read_at` NULL, WARN `거래 수집 덜 읽음`. 시도·구독 **그대로**(못 읽은 줄의 시도를 실패·취소로 보지 않음) | 맞음 — 덜 읽어도 읽은 데까지 저장, 목록에 없다는 이유로 우리 기록을 바꾸지 않음 |
| (다) 우리에게 없는 거래 | 옛 2건(승인 행 2·취소 행 2) | 없음 | 4행 모두 `QUARANTINED/UNMATCHED`, 이어진 시도 없음(`matched_attempt_id` NULL), 다른 행 변화 없음 | 맞음 |
| (가) 결과 불명 ↔ PG 승인 | 다시 다 읽기(3쪽) | 시도 `UNKNOWN`·`PG_RESULT_UNKNOWN`, 구독 FREE, PAID 지급 0, cycle OPEN | 승인 행 `…2063:paid` → `PENDING_APPLY/UNKNOWN_APPROVAL` → 같은 tick 에서 `findCharge`(전송일 1회) `ChargeApproved` → `APPLIED/EFFECT_APPLIED`(세대 1). 시도 `SUCCEEDED`(결제 키 = 샌드박스 tid, errorCode 없음, 수동 확인 아님), 구독 ACTIVE, PAID 지급 ACTIVE 1, cycle PAID, INFO `결제 승인 반영 완료 … kind=PURCHASE`. 11-12 `read_at` 채워짐 | 맞음 — 목록은 발견, 확정은 단건 조회, 승인 요청 재전송 0 |
| (나) 승인 확정 ↔ PG 직접 취소 | 샌드박스에서 직접 전액 취소(`CancelCompleted`) 뒤 다시 읽기 | (가)의 끝 상태 | 새 취소 행(원격 키 = 그 줄의 `tid`, 승인 tid 와 다른 값) → `PENDING_APPLY/UNKNOWN_CANCEL` → `findCancel` `CancelCompleted`, 취소 키 = 목록 키 → `APPLIED/EFFECT_APPLIED`(세대 1). 환불 `RECONCILIATION/SUCCEEDED` 1건, PAID 지급 REVOKED 1·ACTIVE 0, cycle REFUNDED, 구독 `ENDED/REFUNDED`. 승인 행은 같은 키·같은 지문이라 그대로(`FINGERPRINT_CONFLICT` 없음) | 맞음 — PG 로 취소를 보내지 않고 RECONCILIATION 환불로 반영, 지금 cycle 이라 root 종료(C03) |

분류 규칙을 바꾼 경우는 없습니다. 결함은 찾지 못했습니다.

## 샌드박스 호출 (21회 기록, 그중 실제 전송 20회)

| 종류 | 횟수 | 누가 |
|---|---|---|
| `POST /v1/subscribe/regist` | 1 | 시험(준비) |
| `POST /v1/subscribe/{bid}/payments` | 1 | 시험(준비) |
| `GET /v1/transactions` | 13 | 대사 수집 — (라) 3(11-12 1쪽 + 11-11 + 11-10), (가) 5(11-12 3쪽 + 2), (나) 5. 막은 둘째 쪽 1회는 로컬에서 끊어 보내지 않음 |
| `GET /v1/payments/find/{orderId}` | 3 | 대사 `findCharge` 1·`findCancel` 1, 시험의 직접 취소가 원 거래 tid 를 얻는 1 |
| `POST /v1/payments/{tid}/cancel` | 1 | 시험(PG 쪽 직접 취소 = (나)의 입력) |
| `POST /v1/subscribe/{bid}/expire` | 1 | 시험(정리) — `Deleted` |

**정리**: 새로 만든 거래는 취소됐고(대사가 그 취소를 반영), 빌키는 삭제했습니다. 샌드박스에 남은 미취소 거래는 없습니다.

## 민감 값

키·빌키·카드 번호는 출력·기록하지 않았습니다(결과 xml 에서 키 이름·`Basic ` 0건 확인 후 xml 을 지움). 이 문서의 tid·주문번호는 뒤 4자리만입니다.
대역 상점 이름표를 썼으므로 DB 의 `merchant_id` 는 `scripted-mid` 이고 client key 는 시험 DB 에도 들어가지 않았습니다.

## 확인하지 못한 것

- 우리 결제 수단의 빌링키는 대역 PG 가 준 값이라 샌드박스 빌키와 다릅니다 — (나) 뒤의 빌키 삭제 의도가 실제 나이스페이 빌키를 지우는지는 이 실행이 보지 않았습니다(빌키 삭제는 `nicepay-sandbox-2026-11-12.md` 가 봄).
- 날을 넘긴 취소(승인일과 취소일이 다름)에서 취소 줄의 `transactionAt` 이 바뀌는지 — 이번 취소는 같은 날이라 승인 행 지문이 그대로였습니다.
- 부분 취소·`ready`·`failed` 같은 다른 상태의 실제 줄, 하루 500건 이상의 쪽 넘기기, 20쪽 상한(`PAGE_LIMIT`)을 실제 목록으로 만들기(덜 읽음은 중간 쪽 실패로 만들었습니다).
- 앱이 스스로 하루 한 번 수집하는 배선(스케줄러) — 이번에는 서비스를 직접 불렀습니다. 운영 주소의 같은 API(부르지 않았습니다).
