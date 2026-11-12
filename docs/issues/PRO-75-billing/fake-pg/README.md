# 결제 장애 실험용 fake PG (APP-1557)

앱(Spring 서버) DB 와 완전히 독립된 프로세스가 "PG 장부"(sqlite)를 갖는 가짜 PG 입니다. 앱 JVM 을 죽였다 살려도 승인·취소 효과가 남고, "HTTP 요청 수"와 "실제 금전 효과 수"를 따로 셀 수 있으며, 응답 유실·지연·barrier 장애를 주입할 수 있습니다.

**실제 PG 가 아닙니다. 실제 PG 의 계약을 증명하지 않습니다.** 승인·조회·취소는 페이플 문서의 모양을 따릅니다(APP-1585, `토스페이먼츠-결제/조사/D04-PG-경계를-페이플-모양으로.md`·`R12-페이플-정기결제-API-확인.md`): 멱등키가 없고, 같은 주문번호의 두 번째 승인은 거절 코드이며, 조회·취소는 주문번호 + 결제일자(KST)로 찾습니다. 경로·JSON 필드 이름은 페이플이 아니라 예전 모양 그대로입니다. 카드 발급과 거래 목록은 아직 토스 모양입니다(다음 묶음 2b·2c).

## 실행

```
python3 fake_pg.py --port 18080 --db ./fake-pg.sqlite3 \
  --merchant test_sk_fake_a=FAKE_MID_A --allowed-redirect-prefix http://localhost
python3 -m unittest docs/issues/PRO-75-billing/fake-pg/test_fake_pg.py   # 저장소 루트에서
```

- Python 3 표준 라이브러리만 사용합니다. 기본 바인딩은 127.0.0.1 입니다(`--host`). `/_admin/*` 은 인증이 없으니 외부에 열지 마세요.
- `--merchant SECRET=MID` 반복 가능(기본 `test_sk_fake_a=FAKE_MID_A`). 모든 데이터는 merchantId 로 격리되며 다른 상점 데이터는 404, 모르는 시크릿은 401 입니다. 인증은 `Authorization: Basic base64(secret:)`.
- 모든 요청을 한 줄 JSON 으로 stdout 에 남깁니다(시각, op, merchantId, orderId/paymentKey, 멱등키·billingKey 해시 앞 8자, 결과, fault). 시크릿·authKey 는 남기지 않습니다.

## PG API

| 요청 | 설명 |
|---|---|
| `POST /v1/billing/authorizations/issue` `{authKey,customerKey}` | 빌링키 발급. authKey 는 한 번만 교환(재사용 400). 접두어가 카드 종류: `fake-auth-approve-` / `-decline-` / `-noresponse-`(승인 후 응답 없이 연결 종료) / `-issuefail-`(발급 400) |
| `POST /v1/billing/{billingKey}` `{customerKey,amount,orderId,orderName}` | 승인. decline 403 `REJECT_CARD_PAYMENT`, customerKey 불일치 400, orderId 중복 409 `DUPLICATED_ORDER_ID`(**원 결과를 돌려주지 않는다** — 페이플 `SPCD0014`·`SPCD1000` 처럼 원 거래의 성패는 조회로만 안다) |
| `DELETE /v1/billing/{billingKey}` | 빌링키 삭제(APP-1559). 빈 본문 200, 없는 키는 404 `NOT_FOUND_BILLING_KEY`. 결제·거래 기록은 지우지 않는다 |
| `GET /v1/payments/orders/{orderId}?payDate=YYYYMMDD` | 결제 상세(`status` DONE/CANCELED, `cancels`). `payDate` 는 승인 시각의 KST 날짜여야 찾는다 — 날짜가 다르거나 없으면 404 `NOT_FOUND_PAYMENT`(페이플 `PCHK0002`), `payDate` 가 없거나 꼴이 틀리면 400. 결제 키로 찾는 경로는 없다 |
| `POST /v1/payments/orders/{orderId}/cancel` `{payDate,cancelAmount,cancelReason?}` | 전액 취소(금액이 원 승인과 다르면 400). **이미 취소된 주문과 못 찾는 주문(날짜가 다른 것 포함)은 같은 409 `CANCEL_UNAVAILABLE`** 이다 — 페이플 `PAYC0007` 처럼 응답만으로는 둘을 가르지 못한다 |
| `GET /v1/transactions?startDate&endDate&startingAfter&limit` | 승인·취소 각각 1건. `transactionAt`, `transactionKey` 오름차순, `[startDate,endDate)`, limit 기본·최대 100, 없는 startingAfter 는 400 |

`Idempotency-Key`(최대 300자)는 **카드 발급(`/v1/billing/authorizations/issue`)에서만** 받습니다(2b 까지). (상점, 키) 로 요청 지문과 최초 응답(상태코드+본문)을 저장하고, 같은 키+같은 본문은 최초 응답을 재생(효과 없음), 다른 본문은 422 `IDEMPOTENT_REQUEST_BODY_MISMATCH` 입니다. 효과와 멱등 레코드는 한 sqlite 트랜잭션입니다. 승인·취소에 실린 헤더는 무시합니다.

## 카드 인증 페이지

`GET /authorize?customerKey=..&successUrl=..&failUrl=..` 에 카드 선택 버튼이 있습니다(실제 리다이렉트는 `/authorize/choose?kind=approve|decline|noresponse|issuefail|cancel&...` 302). 카드는 successUrl 에 `authKey=<접두어+랜덤>&customerKey=..` 를, 취소는 failUrl 에 `code=PAY_PROCESS_CANCELED` 를 덧붙이며 기존 query 는 보존합니다. `--allowed-redirect-prefix`(기본 `http://localhost`, 뒤가 `:` `/` `?` `#` 또는 끝이어야 함)로 시작하지 않으면 400 입니다.

## 장애 주입·관측 (`/_admin/*`)

- `POST /_admin/faults` `{op, match:{orderId?,paymentKey?,billingKey?}, mode, times:1, delayMs?, barrier?}` — op: issue|charge|cancel|find|transactions. mode:
  - `DROP_RESPONSE_AFTER_EFFECT`: 효과 커밋 후 응답 없이 연결 종료
  - `FAIL_BEFORE_EFFECT_500`: 효과 없이 500
  - `TIMEOUT_BEFORE_EFFECT`: 효과 없이 delayMs 뒤 연결 종료(발급이면 대기 중 같은 멱등키 요청은 409 `IDEMPOTENT_REQUEST_PROCESSING`)
  - `DELAY_AFTER_EFFECT`: 효과 후 delayMs 뒤 정상 응답
  - `HOLD_AFTER_EFFECT`: 효과 후 barrier 가 release 될 때까지 응답 보류(최대 60초)
  - times 만큼 쓰이면 소멸. `GET`/`DELETE /_admin/faults`. 장애 목록은 메모리에만 있어 재시작하면 사라집니다.
- `POST /_admin/barriers/{name}/release`, `GET /_admin/barriers`(`waiting` 대기 요청 수)
- `GET /_admin/ledger?merchantId=` → `httpRequests`(op별 요청 수), `effects`(`billingKeysIssued`, `approvals`, `cancels`), `payments`, `idempotencyReplays`. `GET /_admin/ledger/orders/{orderId}?merchantId=` 는 한 주문의 요청 수·효과 수.
- `POST /_admin/external-cancel` `{merchantId,paymentKey,reason}`: 상점 관리 화면 취소 흉내(앱 요청 없이 취소 거래 생성, `effects.cancels` 에 포함).
- `POST /_admin/clock` `{offsetSeconds}`: 이후 거래 시각(승인 시각 포함)에 오프셋 가산. 다음 한국 자정 직후로 옮기면 「전송은 오늘, 결제일자는 내일」(자정 경계)이 된다. `POST /_admin/backdate` `{merchantId,transactionKey,transactionAt}`: 이미 지난 cursor 앞에 기록 끼워 넣기.
- `POST /_admin/reset`(장부·장애·barrier 전체 초기화), `GET /_admin/health`.
- **연결 거부**는 장애 모드가 아니라 프로세스를 멈춰 만듭니다(포트에 듣는 이가 없어야 클라이언트가 연결 수립 실패를 본다). 같은 `--port`·`--db` 로 다시 띄우면 장부·요청 수는 남고 장애 목록·시계는 사라집니다.

## 한계

- 단일 sqlite 연결을 전역 락으로 직렬화합니다. 부하·성능 실험용이 아닙니다.
- 응답 없음은 연결 종료로 구현해, 클라이언트는 읽기 타임아웃이 아니라 연결 오류를 봅니다. 진짜 타임아웃은 `DELAY_AFTER_EFFECT`/`HOLD_AFTER_EFFECT` 로 만드세요.
- `IDEMPOTENT_REQUEST_PROCESSING` 은 `TIMEOUT_BEFORE_EFFECT` 대기 중에만 관측됩니다(일반 요청은 락 안에서 효과·저장이 끝나므로 동시 요청은 재생 응답을 받습니다).
- 전액 취소만, 통화는 KRW 만, 상세 필드는 일부만 흉내냅니다. 거래 시각은 UTC 밀리초입니다.
- 실제 PG 의 오류 코드·날짜 규칙과 다를 수 있습니다. 페이플의 결제일자가 요청일인지 승인일인지는 문서에 없어(R12 질문 2) 여기서는 승인 시각의 날짜로 둡니다.
- 취소 확정은 페이플이면 거래내역 조회(EVENT_DATE)로 하지만 여기서는 같은 상세 조회로 합니다.
