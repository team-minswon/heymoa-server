# 토스페이먼츠 자동결제 어댑터 (APP-1558)

범위: TEST 모드 요청·응답 매핑. 실제 토스 테스트 상점 호출은 하지 않았고 `TossBillingProviderIT`(MockWebServer)로만 검증했다. LIVE 설정은 기동 실패.
페이플 어댑터는 만들지 않는다. 재전송 보장이 미확인이라 포트의 `retryPolicy` window=null(재전송 금지)로 표현한다.

확인일: 2026-11-11 (문서 본문을 WebFetch 요약으로 확인했고 원문 전체를 대조한 것은 아니다).

## 문서에서 확인한 것

| 항목 | 확인한 사실 | 출처 |
| --- | --- | --- |
| 인증 | `Authorization: Basic base64(secretKey + ":")`, test_sk/live_sk | /reference/using-api/authorization |
| 멱등키 | `Idempotency-Key` 최대 300자·첫 요청 후 15일, POST 에만, 처리 중이면 409 `IDEMPOTENT_REQUEST_PROCESSING`, 키를 바꿔 우회 금지 | 위와 같음 |
| 빌링키 발급 | `POST /v1/billing/authorizations/issue` body `authKey`·`customerKey`. 응답 `billingKey`·`customerKey`·`mId`·`card.issuerCode`·`card.number`·`card.cardType` | /reference, /guides/v2/billing/integration |
| 자동결제 승인 | `POST /v1/billing/{billingKey}` 필수 `amount`·`customerKey`·`orderId`·`orderName`, 승인 최대 60초라 timeout 60초 이상 | /reference |
| 결제 조회 | `GET /v1/payments/orders/{orderId}`, `GET /v1/payments/{paymentKey}` (test_sk/live_sk 로 호출) | /reference |
| status 값 | READY, IN_PROGRESS, WAITING_FOR_DEPOSIT, DONE, CANCELED, PARTIAL_CANCELED, ABORTED, EXPIRED | /reference |
| 응답 필드 | 최상위 `paymentKey`·`orderId`·`totalAmount`·`approvedAt`·`status`, `cancels[]` 의 `cancelAmount`·`cancelReason`·`canceledAt`·`transactionKey`·`cancelStatus` | /reference |
| 빌링키 삭제(APP-1559) | `DELETE /v1/billing/{billingKey}`, 본문 없음. 성공은 빈 본문 200, 실패는 `code`·`message` 에러 객체 | /reference (2026-11-11 WebFetch 요약) |
| 결제 취소 | `POST /v1/payments/{paymentKey}/cancel` 필수 `cancelReason`, 선택 `cancelAmount`(없으면 전액), 멱등키 지원 | /reference |
| 에러 코드(허용 목록 근거) | 승인: INVALID_STOPPED_CARD, INVALID_REJECT_CARD, INVALID_CARD_*, REJECT_CARD_PAYMENT, REJECT_CARD_COMPANY, INVALID_BILL_KEY_REQUEST 등. 취소: ALREADY_CANCELED_PAYMENT, NOT_CANCELABLE_*, REFUND_REJECTED 등. 조회 404: NOT_FOUND_PAYMENT | /reference/error-codes |
| 테스트 헤더 | `TossPayments-Test-Code` 값은 재현할 에러 코드(예 REJECT_CARD_PAYMENT), 특정 API 로 제한되지 않음, test 시크릿 키에서만 동작(라이브면 무시) | /guides/v2/get-started/environment |
| SDK | `payment({customerKey})` 로 초기화, `requestBillingAuth({method, successUrl, failUrl, customerEmail, customerName, ...})`, 성공 쿼리 `authKey`·`customerKey`, successUrl 은 origin 포함 | /sdk/v2/js/payment |

## 확인하지 못한 것

| 항목 | 처리 |
| --- | --- |
| 에러 코드 표에 없는 `IDEMPOTENT_REQUEST_PROCESSING` 의 표 등재(authorization 문서에는 있음)·`UNKNOWN_PAYMENT_ERROR` 의 HTTP 상태 | 허용 목록에 넣지 않아 Unknown |
| 같은 멱등키에 본문이 다를 때의 동작 | 문서에 없음. 같은 attempt 는 같은 본문만 보내는 것을 호출부 전제로 둔다 |
| 승인 응답·발급 응답의 공식 JSON 예시 전체 | 필드명 수준만 확인. stub 은 그 필드만 쓴다 |
| 이미 쓴 authKey 로 재발급 시 응답 코드 | 문서에 없음. INVALID_BILL_KEY_REQUEST 를 발급 거절 목록에서 뺐다(Unknown) |
| 취소 응답의 `cancelStatus` 가 DONE 이 아닌 값 | 값 목록 미확인. 있고 DONE 이 아니면 Unknown |
| 결제 조회 404 코드가 NOT_FOUND_PAYMENT 외에 더 있는지 | NOT_FOUND 도 NotFound 로 본다 |
| 거절 코드의 HTTP 상태 | 2026-11-11 에러 코드 표의 상태(400·403)와 코드가 **둘 다** 맞을 때만 확정 거절. 429·409·408·5xx 는 코드와 무관하게 Unknown |
| 빌링키 삭제의 에러 코드·HTTP 상태(없는 키·이미 지운 키 포함) | 이 경로 전용 목록이 문서에 없음(승인 에러 목록으로 링크). 200 이 아니면 모두 Unknown 으로 두고 다시 시도한다. 한도를 넘으면 WARN 의 `manualReview=true` 로 사람이 본다 |
| callback 경로 | fake 어댑터와 같은 `BillingCallbackUrls`(`app.api.base-url` + `/v1/billing/returns/success|fail` + `setupId`·`state`). provider 가 달라도 callback intake 는 하나다 |

## 결과 분류

허용 목록 방식인 이유: 거절로 잘못 확정하면 이미 승인된 결제를 실패로 두게 되므로, 효과 없음이 문서상 명확한 코드만 거절로 인정한다(`TossErrorCodes`).

| 관측 | 결과 |
| --- | --- |
| 승인 200 + DONE + orderId·totalAmount 일치 | Approved |
| 승인 + 허용 목록 코드와 그 코드의 문서 상태(400/403) | Declined |
| 타임아웃 / 연결 종료 | Unknown(TIMEOUT / CONNECTION) |
| 5xx·429·409, 허용 목록 밖 코드, 해석 불가 본문, 금액·주문번호·고객키 불일치 | Unknown |
| 조회 DONE·CANCELED·PARTIAL_CANCELED | Approved(승인 사실) |
| 조회 ABORTED·EXPIRED + 응답 orderId 가 요청과 같음 | Declined(주문번호 다르거나 없으면 Unknown) |
| 조회 진행 중 상태 | Unknown |
| 조회 404 NOT_FOUND_PAYMENT | NotFound |
| 취소 200 + CANCELED + 마지막 cancels 금액 일치 | Completed |
| 취소 PARTIAL_CANCELED·금액 불일치 | Unknown(격리 대상) |
| 취소 조회·취소 응답의 paymentKey 가 요청과 다름 | Unknown |
| 요청 scope 가 이 어댑터(TOSS·TEST·`billing.toss.merchant-id`)와 다름 | 전송 없이 Unknown + WARN |
| 이미 취소됨 코드 | 조회로 전액 취소 확인 시 Completed, 아니면 Unknown |

## 안전 장치

- Test-Code 는 서버 설정(`billing.toss.test-code`)에만 있고 TEST 에서 **승인 요청에만** 붙는다. 요청 DTO·브라우저 입력 경로는 없다.
- 경로에 빌링키가 들어가므로 공용 `OutboundHttpLoggingInterceptor` 를 이 클라이언트에서 빼고 `BillingPgHttpLog`(경로 템플릿·상태 코드·소요 ms, 호출 지표 유지)를 건다. 어댑터는 orderId·상태 코드·분류·토스 코드만 로그로 남긴다.
- 시크릿 키가 `test_` 로 시작하지 않으면 기동 실패.

## 허용 목록의 코드 (2026-11-11 공식 에러 코드 표 재확인, WebFetch 요약)

문서의 절: 카드 자동결제 승인 / 카드 자동결제 빌링키 발급 요청 / 결제 취소. 값은 문서가 적은 HTTP 상태다.

| 작업 | 허용(상태) | 이번에 추가 |
| --- | --- | --- |
| 승인 | 400: INVALID_STOPPED_CARD, INVALID_REJECT_CARD, INVALID_CARD_EXPIRATION, INVALID_CARD_NUMBER, INVALID_CARD_LOST_OR_STOLEN, NOT_SUPPORTED_CARD_TYPE, INVALID_BILL_KEY_REQUEST / 403: REJECT_CARD_PAYMENT, REJECT_ACCOUNT_PAYMENT, REJECT_CARD_COMPANY | 400 NOT_REGISTERED_CARD_COMPANY, 400 BELOW_MINIMUM_AMOUNT, 403 EXCEED_MAX_AUTH_COUNT, 403 KYC_BLOCKED (카드·한도·금액·차단으로 승인이 거절됐다는 업무 코드) |
| 발급 | 400: INVALID_STOPPED_CARD, INVALID_REJECT_CARD, INVALID_CARD_EXPIRATION, INVALID_CARD_NUMBER, INVALID_CARD_IDENTITY, NOT_SUPPORTED_CARD_TYPE / 403: REJECT_CARD_COMPANY | 400 INVALID_CARD_PASSWORD, 400 INVALID_BIRTH_DAY_FORMAT, 400 NOT_REGISTERED_CARD_COMPANY, 403 EXCEED_MAX_AUTH_COUNT, 403 REJECT_ACCOUNT_PAYMENT. REJECT_CARD_COMPANY 는 기존에 4xx 로 느슨했고 이제 403 |
| 취소 | 400: REFUND_REJECTED, NOT_MATCHES_REFUNDABLE_AMOUNT / 403: NOT_CANCELABLE_PAYMENT, NOT_CANCELABLE_AMOUNT, EXCEED_MAX_REFUND_DUE, EXCEED_CANCEL_LIMIT | 403 NOT_ALLOWED_PARTIAL_REFUND, 403 NOT_ALLOWED_PARTIAL_REFUND_WAITING_DEPOSIT, 403 NOT_CANCELABLE_PAYMENT_FOR_DORMANT_USER, 400 EXCEED_CANCEL_AMOUNT_DISCOUNT_AMOUNT |

넣지 않은 코드(애매하거나 효과가 있을 수 있음):

| 코드 | 이유 |
| --- | --- |
| DUPLICATED_ORDER_ID, NOT_MATCHES_CUSTOMER_KEY | 앞선 승인이 있을 수 있거나 데이터 불일치. 조회·점검 대상 |
| INVALID_REQUEST(승인·발급·취소) | 「요청 형식 오류」뿐이라 어느 쪽 잘못인지·효과 없음이 문서에 분명하지 않음 |
| INVALID_CARD_INSTALLMENT_PLAN, NOT_SUPPORTED_INSTALLMENT_PLAN_CARD_OR_MERCHANT, NOT_SUPPORTED_MONTHLY_INSTALLMENT_PLAN | 우리는 할부를 보내지 않는다. 나오면 요청 계약이 어긋난 것이라 점검 대상 |
| INVALID_EMAIL, NOT_SUPPORTED_METHOD | 같은 이유(우리가 보내지 않는 필드) |
| UNAUTHORIZED_KEY(401), INCORRECT_BASIC_AUTH_FORMAT(403) | 설정 오류. 카드 거절로 확정하지 않는다 |
| PROVIDER_ERROR(400, 취소), FORBIDDEN_CONSECUTIVE_REQUEST·FORBIDDEN_REQUEST(403), NOT_AVAILABLE_BANK | 일시 오류·재시도 대상 또는 효과 없음이 불분명 |
| 계좌 환불 코드(INVALID_REFUND_ACCOUNT_*, INVALID_BANK, FORBIDDEN_BANK_REFUND_REQUEST, FAILED_CLOSED_ACCOUNT_REFUND) | 카드 전용 범위 밖 |
| 모든 500 코드(FAILED_*, COMMON_ERROR), IDEMPOTENT_REQUEST_PROCESSING(409), UNKNOWN_PAYMENT_ERROR | 서버 오류·처리 중·알 수 없음 — 효과가 있었을 수 있다 |
