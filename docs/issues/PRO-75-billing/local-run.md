# 결제 첫 구매 로컬 스모크 (APP-1556)

시험 프로필에는 `@EnableScheduling` 이 없어 `BillingTickScheduler` 배선은 테스트가 못 본다. 서버를 실제로 띄워 **아무 조회 없이** tick 만으로 발급·승인·지급이 끝나는지 본다.

## 준비

팀 로컬 DB(`deploy/db/postgres`)에 이 브랜치 마이그레이션이 남지 않게 버리는 컨테이너를 쓴다.

```bash
docker run -d --rm --name pro75-smoke-pg -e POSTGRES_DB=heymoa -e POSTGRES_USER=heymoa -e POSTGRES_PASSWORD=heymoa -p 55432:5432 postgres:18.4
docker run -d --rm --name pro75-smoke-valkey -p 56379:6379 valkey/valkey:9.1
python3 -I docs/issues/PRO-75-billing/fake-pg/fake_pg.py --port 18080 --db <임시 디렉터리>/fake-pg.sqlite3 &
./gradlew bootJar
```

## 기동 (local 프로필)

| 환경변수 | 값 | 왜 |
|---|---|---|
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:55432/heymoa` | 버리는 DB |
| `REDIS_PORT` | `56379` | 버리는 Valkey |
| `AWS_SQS_LISTENER_ENABLED` | `false` | 로컬에 AWS 자격이 없으면 큐 확인에서 기동이 죽는다 |
| `BILLING_FAKE_ENABLED` | `true` | fake PG 어댑터 빈 |
| `BILLING_ENFORCED_WORKSPACE_IDS` | 집행할 공간 TSID 하나 | 기본 빈 목록이면 아무것도 안 돈다 |

fake 접속값(`BILLING_FAKE_BASE_URL`·`BILLING_FAKE_SECRET_KEY`)·어댑터 상점(`BILLING_FAKE_MERCHANT_ID`, 기본 `heymoa-fake` — 새 contract 의 scope 가 이 값이다)은 local 기본값을 쓴다. fake 서버 장부의 상점 `FAKE_MID_A` 는 시크릿으로 정해지는 fake 쪽 이름이라 이 값과 다르다. 비밀값은 local 프로필 값이다.

```bash
java -jar build/libs/heymoa-server-0.0.1-SNAPSHOT.jar
```

Flyway 가 끝나면 집행 공간·ADMIN 사용자·멤버 행(`workspaces`·`users`·`workspace_members`)을 psql 로 넣고, local `auth.access-token.secret` 으로 HS256 접근 토큰(`sub`=사용자, `token_type`=access)을 만들어 `access_token` 쿠키로 보낸다.

## 흐름

1. `POST /v1/workspaces/{id}/billing/setups` → 201, `data.setupId`
2. `POST /v1/workspaces/{id}/billing/setups/{setupId}/card` `{"cardNumber":"4111111111111111","expiryMonth":"12","expiryYear":"30","identity":"800101","passwordPrefix":"12"}` → 200 `setupStatus=ISSUED`(서버가 그 자리에서 fake 에 빌키 발급을 부른다. 거절 시험은 `4000000000000002`)
3. **조회하지 않고** 20초 기다린다(실행 tick 5초가 첫 승인을 보낸다)

## 확인

```sql
select status from billing_setups;                                              -- ISSUED
select status, attempt_number from billing_payment_attempts;                    -- SUCCEEDED, 1
select count(*) from billing_entitlement_grants where source_kind = 'PAID';     -- 1
select status from billing_subscriptions;                                       -- ACTIVE
```

```bash
curl -s 'localhost:18080/_admin/ledger?merchantId=FAKE_MID_A'   # httpRequests.issue=1·charge=1, effects.billingKeys=1·approvals=1
```

서버 로그에 `결제 실행 tick 완료` 가 스레드 `billing-execute-1` 로 찍히면 전용 풀 배선이다. 로그에 빌링키·카드번호가 없어야 한다(`grep -c 'bk_\|4111111111111111\|cardPw'` → 0).

## 정리

서버·fake 프로세스를 끄고 `docker stop pro75-smoke-pg pro75-smoke-valkey`(`--rm` 이라 지워진다).

## 2026-11-11 결과 (카드 등록이 토스식 발급이던 때)

> 당시 기준이며, 그 뒤 카드 등록은 나이스페이 어댑터의 서버 발급(APP-1600)으로 바뀌었다.

위 네 SQL 이 ISSUED·SUCCEEDED 1·PAID grant 1·ACTIVE, fake 장부 요청 issue 1·charge 1, 효과 발급 1·승인 1, 멱등 재생 0. complete 뒤 첫 실행 tick 3초 안에 끝났다.

## web 을 붙여 끝까지 눌러 보기 (2026-11-13, V06 R1)

카드 정보를 우리 화면에서 받는 방식(APP-1600)으로 바꾼 뒤에는 web 과 server 를 실제로 이어 본 적이 없었다. web 의 화면 시험은 브라우저 안의 목으로 돌아 서버를 거치지 않는다. 그래서 로컬에서 실제 서버(나이스페이 TEST = 샌드박스)에 web 을 붙여 한 번 끝까지 눌렀다.

| 무엇 | 값 |
|---|---|
| server | 위와 같은 버리는 postgres·valkey, bootJar 를 8080 에. `BILLING_FAKE_ENABLED=false`, `BILLING_DEFAULT_PROVIDER=NICEPAY`, `BILLING_NICEPAY_MODE=TEST`, 키 둘은 저장소 밖 파일에서 읽는다. `BILLING_ENFORCED_WORKSPACE_IDS`=시드한 공간, `OPERATOR_EMAILS`=시드한 둘째 ADMIN 의 이메일(APP-1615 전에는 `BILLING_OPERATOR_USER_IDS`=사용자 id) |
| 주소 | `--app.api.base-url=http://localhost:8080 --app.web.base-url=http://localhost:3000`(local 프로필의 CORS 허용 출처가 3000 이다) |
| web | `NEXT_PUBLIC_API_BASE_URL=http://localhost:8080 NEXT_PUBLIC_API_MOCKING=disabled AUTH_COOKIE_DOMAIN=` 로 `next dev -p 3000`. 목 모드로 띄운 적이 있으면 `.next` 를 먼저 지운다 |
| 로그인 | 하네스와 같다. local 비밀값으로 만든 HS256 접근 토큰을 `localhost` 의 `access_token` 쿠키로 넣는다(갱신 토큰 없음, 1시간) |
| 시험 카드 | 하네스의 승인 카드 값. 샌드박스는 정해진 결과만 돌려주어 거절은 만들 수 없다 |

누른 순서와 결과(모두 통과): 요금제 탭 → 「Pro 시작하기」 → 주문서에 카드 입력·두 동의 → 결제 완료 화면 → 요금제·결제 관리·내 결제 내역 → 구독 해지 → 재개 → 카드 변경(iframe) → 운영자 환불(API, 운영자가 아니면 404) → 환불 뒤 화면 → 같은 공간에서 다시 구매. 카드 표시·영수증 주소·기간 끝 시각이 샌드박스 응답에서 온다. 앱 로그의 시험 카드번호·키·`encData`·`cardPw` 는 0건.

찾은 것:

- 주문서와 카드 변경 문서를 열 때마다 web 의 서버 렌더가 쿠키 없이 워크스페이스·결제 상태를 조회하다 401 → 갱신 실패로 끝나고 브라우저가 다시 그렸다. web 에서 서버 prefetch 로 고쳤다(web `a76b5176`).
- `/v1/events` 404 와 그에 따른 `GlobalExceptionHandler` WARN 은 로컬에서 `user-event-stream.enabled` 가 꺼져 있어서다(web 은 폴링으로 돈다). 운영 태스크 정의는 켠다.
- `heymoa-outbound` 큐 전송 ERROR 는 로컬에 SQS 가 없어서다. 결제 완료·환불 완료 메일 의도는 아웃박스에 PENDING 으로 남고 결제 상태는 영향받지 않았다.

못 본 것: 카드 거절, 갱신(한 달 뒤), 자정 경계, 메일 실제 발송, 녹음 사용량이 쌓이는 흐름(음성 인식 키 없음).
