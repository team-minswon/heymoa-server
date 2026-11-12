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

fake 접속값(`BILLING_FAKE_BASE_URL`·`BILLING_FAKE_SECRET_KEY`)·어댑터 상점(`BILLING_FAKE_MERCHANT_ID`, 기본 `heymoa-fake` — 새 contract 의 scope 가 이 값이다)과 callback 주소(`app.api.base-url`)는 local 기본값을 쓴다. fake 서버 장부의 상점 `FAKE_MID_A` 는 시크릿으로 정해지는 fake 쪽 이름이라 이 값과 다르다. 비밀값은 local 프로필 값이다.

```bash
java -jar build/libs/heymoa-server-0.0.1-SNAPSHOT.jar
```

Flyway 가 끝나면 집행 공간·ADMIN 사용자·멤버 행(`workspaces`·`users`·`workspace_members`)을 psql 로 넣고, local `auth.access-token.secret` 으로 HS256 접근 토큰(`sub`=사용자, `token_type`=access)을 만들어 `access_token` 쿠키로 보낸다.

## 흐름

1. `POST /v1/workspaces/{id}/billing/setups` → 201, `data.registration.redirectUrl`
2. 그 주소(fake `/authorize`)에서 「승인되는 카드」 링크(`/authorize/choose?kind=approve…`)를 따라가면 결제창이 빌링키를 실은 폼을 서버 `/v1/billing/returns/success?…` 로 POST → 303 `{web}/billing/setups/{setupId}` (`Cache-Control: no-store`, `Referrer-Policy: no-referrer`)
3. `POST /v1/workspaces/{id}/billing/setups/{setupId}/complete` → 202 `ISSUING`
4. **조회하지 않고** 20초 기다린다(실행 tick 5초)

## 확인

```sql
select status from billing_setups;                                              -- ISSUED
select status, attempt_number from billing_payment_attempts;                    -- SUCCEEDED, 1
select count(*) from billing_entitlement_grants where source_kind = 'PAID';     -- 1
select status from billing_subscriptions;                                       -- ACTIVE
```

```bash
curl -s 'localhost:18080/_admin/ledger?merchantId=FAKE_MID_A'   # httpRequests.verify=1·charge=1, effects.billingKeys=1·approvals=1
```

서버 로그에 `결제 실행 tick 완료` 가 스레드 `billing-execute-1` 로 찍히면 전용 풀 배선이다. 로그에 빌링키·state 가 없어야 한다(`grep -c 'bk_\|state='` → 0).

## 정리

서버·fake 프로세스를 끄고 `docker stop pro75-smoke-pg pro75-smoke-valkey`(`--rm` 이라 지워진다).

## 2026-11-11 결과 (카드 등록이 토스식 발급이던 때)

위 네 SQL 이 ISSUED·SUCCEEDED 1·PAID grant 1·ACTIVE, fake 장부 요청 issue 1·charge 1, 효과 발급 1·승인 1, 멱등 재생 0. complete 뒤 첫 실행 tick 3초 안에 끝났다.
