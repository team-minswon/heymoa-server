# 결제 장애 실험용 fake PG (APP-1557·APP-1600)

앱(Spring 서버) DB 와 완전히 독립된 프로세스가 "PG 장부"(sqlite)를 갖는 가짜 PG 입니다. 앱 JVM 을 죽였다 살려도 승인·취소 효과가 남고, "HTTP 요청 수"와 "실제 금전 효과 수"를 따로 셀 수 있으며, 응답 유실·지연·barrier 장애를 주입할 수 있습니다.

**실제 PG 가 아닙니다. 실제 PG 의 계약을 증명하지 않습니다.** 나이스페이(신 API) 문서의 모양을 따릅니다(APP-1600, `토스페이먼츠-결제/조사/자료/nicepay/`): 멱등키가 없고, 같은 주문번호의 두 번째 승인은 거절 코드이며, 조회·취소는 주문번호 + 날짜(KST)로 찾습니다. 카드 등록은 **서버가 카드 정보로 빌키 발급을 부르고**(`POST /v1/billing/issue`) 발급마다 **새 빌링키**를 받습니다 — 나이스페이처럼 한 카드로 키를 여러 개 만들 수 있습니다. 카드 번호는 장부에도 로그에도 남기지 않고 끝 4자리만 둡니다. 경로·JSON 필드 이름은 나이스페이가 아니라 이 fake 의 것이고 암호화(`encData`)는 흉내 내지 않습니다(평문 JSON). 거래 목록은 **날짜(KST) 하나씩·최신순**이고 `hasMore`·`lastKey` 로 페이지를 넘깁니다(대사 시험용 — 나이스페이 신 API 에는 이 조회가 없습니다).

## 실행

```
python3 fake_pg.py --port 18080 --db ./fake-pg.sqlite3 \
  --merchant test_sk_fake_a=FAKE_MID_A [--list-page-size 100]
python3 -m unittest docs/issues/PRO-75-billing/fake-pg/test_fake_pg.py   # 저장소 루트에서
```

- Python 3 표준 라이브러리만 사용합니다. 기본 바인딩은 127.0.0.1 입니다(`--host`). `/_admin/*` 은 인증이 없으니 외부에 열지 마세요.
- `--merchant SECRET=MID` 반복 가능(기본 `test_sk_fake_a=FAKE_MID_A`). 모든 데이터는 merchantId 로 격리되며 다른 상점 데이터는 404, 모르는 시크릿은 401 입니다. 인증은 `Authorization: Basic base64(secret:)`.
- 모든 요청을 한 줄 JSON 으로 stdout 에 남깁니다(시각, op, merchantId, orderId/paymentKey, billingKey 해시 앞 8자, 결과, fault). 시크릿·빌링키 원문은 남기지 않습니다.

## PG API

| 요청 | 설명 |
|---|---|
| `POST /v1/billing/issue` `{orderId,cardNo,expYear,expMonth,idNo,cardPw}` | 빌키 발급(나이스페이 `/v1/subscribe/regist` 자리). 200 `{orderId, billingKey, cardName}` — 발급마다 새 키. 발급 거절 시험 카드는 403 `REJECT_CARD_PAYMENT`(키 없음), 값이 숫자가 아니면 400 |
| `POST /v1/billing/{billingKey}` `{customerKey?,amount,orderId,orderName}` | 승인. 키의 카드 종류가 decline 이면 403 `REJECT_CARD_PAYMENT`, noresponse 면 승인 후 응답 없이 연결 종료, orderId 중복 409 `DUPLICATED_ORDER_ID`(**원 결과를 돌려주지 않는다** — 원 거래의 성패는 조회로만 안다). customerKey 는 대조하지 않는다 |
| `DELETE /v1/billing/{billingKey}` | 빌링키 삭제(나이스페이 `/v1/subscribe/{bid}/expire` 자리). 빈 본문 200, 없는 키는 404 `NOT_FOUND_BILLING_KEY`. 결제·거래 기록은 지우지 않는다 |
| `GET /v1/payments/orders/{orderId}?payDate=YYYYMMDD` | 결제 상세(`status` DONE/CANCELED, `cancels`). `payDate` 는 승인 시각의 KST 날짜여야 찾는다 — 날짜가 다르거나 없으면 404 `NOT_FOUND_PAYMENT`(나이스페이 `orderDate` 필수), `payDate` 가 없거나 꼴이 틀리면 400. 결제 키로 찾는 경로는 없다 |
| `POST /v1/payments/orders/{orderId}/cancel` `{payDate,cancelAmount,cancelReason?}` | 전액 취소(금액이 원 승인과 다르면 400). **이미 취소된 주문과 못 찾는 주문(날짜가 다른 것 포함)은 같은 409 `CANCEL_UNAVAILABLE`** 이다 — 응답만으로는 둘을 가르지 못한다(어댑터가 조회로 확정) |
| `GET /v1/transactions?date=YYYYMMDD[&lastKey=]` | 그 날짜(거래 시각의 KST 날짜)의 거래, 승인·취소 각각 1건. `transactionAt`·`transactionKey` **내림차순**(최신 먼저), 한 쪽 `--list-page-size`(기본 100)건. 200 `{transactions, hasMore, lastKey}` — 다음 쪽은 `lastKey` 뒤부터이고 `hasMore=false` 가 끝. 없는 lastKey 는 400 `INVALID_LAST_KEY`, date 꼴이 틀리면 400 |

멱등키를 받지 않습니다(`Idempotency-Key` 헤더가 와도 무시합니다).

## 시험 카드

| 카드번호(Luhn) | 동작 |
|---|---|
| `4000000000000002` | 발급 거절(403, 키 없음) |
| `4000000000000069` | 발급되고 그 키의 승인은 403 `REJECT_CARD_PAYMENT` |
| `4000000000000077` | 발급되고 그 키의 승인은 효과 뒤 응답 없이 연결 종료 |
| 그 밖 | 발급·승인 |

키의 카드 종류는 장부의 `billing_keys.kind` 열이라 하네스가 첫 승인 뒤 바꿀 수 있습니다(G2).

## 장애 주입·관측 (`/_admin/*`)

- `POST /_admin/faults` `{op, match:{orderId?,paymentKey?,billingKey?,date?,continued?}, mode, times:1, delayMs?, barrier?}` — op: issue|charge|cancel|find|transactions. 발급은 `orderId`(등록 id)로 고른다 — `{op:issue, match:{orderId}, mode:DROP_RESPONSE_AFTER_EFFECT}` 가 「키는 생기고 응답을 잃음」이다. 거래 목록은 `date`(YYYYMMDD)와 `continued`(`"true"` = lastKey 가 있는 다음 쪽)로 고를 수 있어, `{op:transactions, match:{continued:"true"}, mode:FAIL_BEFORE_EFFECT_500}` 이 「목록을 읽는 도중 실패」입니다. mode:
  - `DROP_RESPONSE_AFTER_EFFECT`: 효과 커밋 후 응답 없이 연결 종료
  - `FAIL_BEFORE_EFFECT_500`: 효과 없이 500
  - `TIMEOUT_BEFORE_EFFECT`: 효과 없이 delayMs 뒤 연결 종료
  - `DELAY_AFTER_EFFECT`: 효과 후 delayMs 뒤 정상 응답
  - `HOLD_AFTER_EFFECT`: 효과 후 barrier 가 release 될 때까지 응답 보류(최대 60초)
  - times 만큼 쓰이면 소멸. `GET`/`DELETE /_admin/faults`. 장애 목록은 메모리에만 있어 재시작하면 사라집니다.
- `POST /_admin/barriers/{name}/release`, `GET /_admin/barriers`(`waiting` 대기 요청 수)
- `GET /_admin/ledger?merchantId=` → `httpRequests`(op별 요청 수), `effects`(`billingKeys` — 지금 살아 있는 키 수, `approvals`, `cancels`), `payments`. `GET /_admin/ledger/orders/{orderId}?merchantId=` 는 한 주문의 요청 수·효과 수.
- `POST /_admin/external-cancel` `{merchantId,paymentKey,reason}`: 상점 관리 화면 취소 흉내(앱 요청 없이 취소 거래 생성, `effects.cancels` 에 포함).
- `POST /_admin/clock` `{offsetSeconds}`: 이후 거래 시각(승인 시각 포함)에 오프셋 가산. 다음 한국 자정 직후로 옮기면 「전송은 오늘, 결제일자는 내일」(자정 경계)이 된다. `POST /_admin/backdate` `{merchantId,orderId,transactionAt}`: 그 주문의 **목록 거래**(승인·취소) 시각을 옮긴다. 결제의 결제일자(조회·취소의 열쇠)는 그대로다 — 수집이 닫힌 날만 읽어 하네스가 「어제의 거래」를 만들 때 쓴다.
- `POST /_admin/reset`(장부·장애·barrier 전체 초기화), `GET /_admin/health`.
- **연결 거부**는 장애 모드가 아니라 프로세스를 멈춰 만듭니다(포트에 듣는 이가 없어야 클라이언트가 연결 수립 실패를 본다). 같은 `--port`·`--db` 로 다시 띄우면 장부·요청 수는 남고 장애 목록·시계는 사라집니다.

## 한계

- 단일 sqlite 연결을 전역 락으로 직렬화합니다. 부하·성능 실험용이 아닙니다.
- 응답 없음은 연결 종료로 구현해, 클라이언트는 읽기 타임아웃이 아니라 연결 오류를 봅니다. 진짜 타임아웃은 `DELAY_AFTER_EFFECT`/`HOLD_AFTER_EFFECT` 로 만드세요.
- 전액 취소만, 통화는 KRW 만, 상세 필드는 일부만 흉내냅니다. 거래 시각은 UTC 밀리초입니다.
- 실제 PG 의 오류 코드·날짜 규칙과 다를 수 있습니다. 나이스페이 `orderDate`(주문일자)가 요청일인지 승인일인지는 문서에 없어 여기서는 승인 시각의 날짜로 둡니다(어댑터는 전송 날짜와 다음 날을 본다).
- 결과 코드는 나이스페이의 `resultCode` 가 아니라 이 fake 의 `code` 입니다(나이스페이 코드 가르기는 어댑터 시험 `NicepayBillingProviderIT` 몫).
- 거래 목록은 대사 시험용 흉내입니다. 승인·취소가 처음부터 따로인 행이고, 닫히지 않은 날(오늘)을 읽는 동안 순서가 바뀌는 것도 흉내 내지 않습니다(수집이 오늘을 읽지 않으므로).
