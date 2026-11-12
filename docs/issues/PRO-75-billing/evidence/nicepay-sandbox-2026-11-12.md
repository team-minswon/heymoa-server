# 나이스페이 샌드박스 끝에서 끝 확인 (2026-11-12, `6018d9d2`)

우리 server(bootJar, local 프로필, 대행사 `NICEPAY`·`mode=TEST`, fake PG 끔)를 나이스페이 TEST 상점 샌드박스(`https://sandbox-api.nicepay.co.kr`)에 붙여
실제 HTTP API 로 카드 등록 → 첫 결제 → 운영자 전액 환불 → 빌키 삭제를 돌렸습니다. 운영 주소는 부르지 않았습니다. 카드 값은 시험용 가짜 값(`4111…1111`, 12/30, 생년월일·비밀번호 앞 두 자리 시험값)입니다.
실행 `N1-20261112T073246Z-a52910`, 16:32~16:33 KST, 판정 17단계 중 16 통과·1 설명(아래 「민감 값」).

## 구성

앱 → 로컬 중계(일회성 스크립트 안, `billing.nicepay.base-url` 로 가리킴) → 샌드박스. 중계는 요청을 그대로 보내고 응답의 **모양**(키 이름·`resultCode`·`status`·시각·금액)만 기록합니다.
첫 빌키 승인 하나는 샌드박스의 응답을 받은 뒤 앱에 돌려주지 않고 연결을 끊어 「응답 유실」을 만들었습니다. Postgres·Valkey·시드·앱 기동은 하네스 `harness.py` 의 `Run` 을 그대로 씁니다.

재현: 저장소 밖 스크립트 `/private/tmp/claude-501/-Users-kms--claude-spares-spare-R98ZAp/5d85dfb0-0410-4ab1-b7c6-902807ef60e4/scratchpad/nicepay-e2e/e2e.py`(저장소 루트를 인자로).
필요한 환경 변수는 `NICEPAY_SANDBOX_CLIENT_KEY`·`NICEPAY_SANDBOX_SECRET_KEY` 둘이고, 앱에는 `BILLING_NICEPAY_CLIENT_KEY`·`BILLING_NICEPAY_SECRET_KEY`·`BILLING_NICEPAY_BASE_URL`·`BILLING_DEFAULT_PROVIDER=NICEPAY`·`BILLING_FAKE_ENABLED=false`·`BILLING_OPERATOR_USER_IDS` 로 넘깁니다.
앱 인자는 하네스 `COMMON_ARGS`(리스 8초·불명 재조회 2초·tick 1~2초) + `--billing.recovery-claim-limit=3`. 실제 외부를 부르므로 저장소 시험에 넣지 않습니다(rule `testing`).

## 단계별 결과

| 단계 | 샌드박스 호출(HTTP·resultCode·status) | 우리 쪽 결과 | 판정 |
|---|---|---|---|
| 등록 열기 | — | 201 | 통과 |
| 카드 제출 → 빌키 발급 | `regist` 200·`0000`·`issued` | 200 `ISSUED`, 등록 행 `ISSUED`, 수단 `ACTIVE`·암호문만 저장, 카드 표시값 `{issuer: 삼성, number: ****1111}` | 통과 |
| 첫 승인(응답 유실) | `payments` 200·`0000`·`paid` — 앱에는 연결 끊김 | 시도 `PROCESSING → UNKNOWN`, 분류 `ChargeUnknown`(statusCode 없음) | 통과 |
| 복구 조회 | `find?orderDate=전송일` 200·`0000`·`paid` | 같은 시도가 `SUCCEEDED`(세대 2), `errorCode` 없음, 수동 확인 아님. **승인 HTTP 1(재전송 0)** | 통과 |
| 승인 시각·금액·tid | `paidAt=2026-11-12T16:33:01.000+0900`, `amount=24900` | `approved_at` 16:33:01 KST(같은 시각), `amount_krw=24900`, `payment_key`(tid) 30자 저장 | 통과 |
| 구독·결제 내역 | — | 구독 `ACTIVE`, 지급 `PAID/ACTIVE`, `GET …/billing/payments` 에 `SUCCEEDED` 한 건 | 통과 |
| 운영자 전액 환불 | `find`(승인 날짜) 200·`paid` → `cancel` 200·`0000`·`cancelled`, `balanceAmt=0`, **`cancelledTid=null`**, `cancels[0].tid` 있음 | 202 접수 → 환불 `OPERATOR/SUCCEEDED`(세대 1), 분류 `CancelCompleted` | 통과 |
| 구독 종료·빌키 삭제 | `expire` 200·`0000` | 구독 `ENDED/REFUNDED`, 삭제 예약(`reason=refunded`) → 수단 `REVOKED`·암호문 NULL, 시도 1 | 통과 |
| 이미 지운 빌키 재삭제 | `expire` ×3 모두 200·**`9999`** | 지운 뒤 암호문을 DB 에서 되돌리고 삭제 의도를 다시 열어 실행. 매번 `Unknown`(WARN `결제 빌링키 삭제 결과 불명`) → 3회(한도) 뒤 `수동 확인 전환`, 다음 시각 NULL | 통과 |
| 수동 확인 뒤 | 6초 더 기다려도 `expire` 추가 0 | 운영자 검토 목록에 `KEY_DELETION` 한 건, ERROR `결제 이상 감지:` 한 줄 | 통과 |
| PG 경계 로그 | — | 경로는 `/v1/subscribe/regist`·`/v1/subscribe/{bid}/payments`·`/v1/subscribe/{bid}/expire`·`/v1/payments/find/{orderId}`·`/v1/payments/{tid}/cancel` 템플릿만(18줄) | 통과 |

## 민감 값

실제 앱 로그 파일과 `billing%` 표 전부(`SELECT *`)를 실행 끝에 훑었습니다. 시험 카드번호·생년월일 시험값·시크릿 키·샌드박스가 준 빌키(중계가 응답에서 본 값)·`encData`·`cardPw`·`passwordPrefix`·`Basic ` 모두 로그 0·DB 0건입니다.
**client key 는 DB 에 4건** 있습니다 — 설계대로 상점 scope 의 `merchant_id`(`billing_contracts`·`billing_payment_methods`·`billing_payment_attempts` 등)로 저장합니다. client key 는 결제창 JS 에 실리는 공개 키라 비밀로 보지 않았고, 로그에는 0건입니다.
원본 로그·DB 는 scratchpad 임시 폴더에만 두고 지웠습니다. 이 문서에 키·빌키·tid·주문번호 값은 적지 않습니다.

## 연결 코드와 비교 (「이미 확인된 것」 포함)

- **없는 주문 조회 `404/U107`**: 지금은 404 를 `Unknown(UNREADABLE_RESPONSE)` 로 둡니다(못 찾음을 확정하지 않음). 승인 복구에서는 못 찾음과 불명이 같은 길(다음 재조회 → 한도 뒤 수동 확인)이라 U107 을 「대행사에 없음」으로 바꿔도 얻는 것이 없고,
  U107 은 주문일자가 틀려도 같은 코드로 올 수 있어(우리는 두 날짜를 보지만 대행사 쪽 기록 지연은 모른다) 「없음」을 확정하면 오히려 위험합니다. **그대로 두기를 권합니다.** 취소 쪽(원 거래 조회가 U107)도 모순이라 불명 → 수동 확인이 맞습니다.
- **재삭제 `9999`(문서의 `A126` 아님)**: `9999` 는 「일시적인 오류」라 Deleted 로 볼 근거가 없고 지금처럼 `Unknown` 이 맞습니다. 삭제 흐름은 끝없이 돌지 않습니다 — `recovery-claim-limit`(운영 기본 20, 간격 1분×회차 최대 10배) 뒤 수동 확인으로 멈추고 검토 목록·결제 이상 감지 ERROR 로 사람 눈에 보입니다(한도 3으로 실측). 정상 흐름은 빌키를 한 번만 지우므로 이 경로는 우리가 결과를 잃은 삭제를 다시 보낼 때만 탑니다. 샌드박스만의 동작인지 운영도 `9999` 인지는 확정할 수 없습니다(삭제 뒤 빌키 상태를 조회하는 API 가 없음). **코드는 고치지 않았습니다.**
- **`cancelledTid=null`**: 취소 응답·조회 모두 `cancelledTid` 가 null 이어도 `cancels[]` 마지막 원소의 `tid`·`cancelledAt` 으로 완료를 판정해 `SUCCEEDED` 가 됐습니다(코드의 대체 경로가 실제로 쓰였습니다).
- 승인·조회 응답의 `cancelledAt` 은 미취소일 때 `"0"` 이고 코드가 「없음」으로 읽습니다. 발급 성공은 `0000`(`F100` 아님)이었습니다.

## 샌드박스로 확인하지 못한 것

- 카드 거절·상점 설정 오류 코드(샌드박스는 정해진 값만 돌려줌), 자정 경계(다음 날 조회), 연결 거부 「보내지 못했음」(샌드박스 앞에서 끊은 것이 아니라 응답 뒤에서 끊음), 거래 대사(나이스페이 포트 없음), 갱신 결제.
- 운영 이미지의 OTel `url.full` 에 빌키 경로가 남는지(로컬은 에이전트 없이 돌림).
