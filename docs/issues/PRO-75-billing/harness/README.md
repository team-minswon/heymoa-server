# 결과 불명 복구·카드 등록 하네스 (APP-1557·APP-1585)

독립 fake PG(`../fake-pg/fake_pg.py`)와 앱 child JVM 재기동으로 결제의 「결과 불명 복구」를 재현하고 증거(`../evidence/<runId>/`)를 남깁니다.
저장소 테스트 스위트에 넣지 않습니다 — 실제 외부 프로세스·컨테이너를 부르므로 사람이 명령으로 돌립니다.

```bash
# 저장소 루트에서. Docker·Java 25 필요. bootJar 를 한 번 빌드한다
python3 -I docs/issues/PRO-75-billing/harness/harness.py all
python3 -I docs/issues/PRO-75-billing/harness/harness.py A2 A5 --skip-build   # 일부만, 이미 만든 jar 로
```

실행마다 소유하는 것: 전용 `postgres:18.4`·`valkey/valkey:9.1` 컨테이너(빈 포트, 끝나면 `docker rm -f`), fake PG 프로세스(전용 sqlite),
bootJar 복사본의 `java -jar`(local 프로필, `local-run.md` 의 환경변수, `billing.fake.enabled=true`, 집행 공간 2개, tick·lease 를 짧게).
시드(사용자 2·워크스페이스 2·공간마다 ADMIN 멤버 2 — 두 번째 공간은 K2 만 쓴다)는 psql 로 넣고 local 비밀값으로 HS256 접근 토큰을 만들어 `access_token` 쿠키로 씁니다.
원본 로그·sqlite 는 임시 폴더에만 두고 지웁니다(`--keep-tmp` 로 남길 수 있음). evidence 에는 정제한 요약만 남습니다.

| 시나리오 | 주입 | 기대 |
|---|---|---|
| A1 승인 응답 유실 | charge `DROP_RESPONSE_AFTER_EFFECT` | UNKNOWN → 조회로만 SUCCEEDED(재전송 없음). 승인 효과 1·승인 HTTP 1·PAID 지급 1 |
| A2 승인 중 앱 종료 | charge `HOLD_AFTER_EFFECT` 동안 앱 SIGKILL → release → 재기동 | 새 attempt 없음, 재기동 전후 id·orderId 같음, 조회로만 확정 — 승인 HTTP 1·승인 효과 1·지급 1 |
| A3 결과 TX 직전 종료 | charge `HOLD_AFTER_EFFECT` 동안 하네스가 별도 psql 세션에서 그 구독 행을 `SELECT … FOR UPDATE` → release → 앱 결과 TX 가 그 잠금에서 기다리는 것을 `pg_blocking_pids` 로 확인 → SIGKILL → 하네스 COMMIT → 재기동 | A2 와 같음. 결과 반영은 root(구독) 행을 가장 먼저 잠그므로(root → cycle → attempt) 응답을 받은 뒤 커밋 전에 멈춘다. 잠금 직전·죽인 순간·잠금을 푼 뒤 모두 PROCESSING 이고 구독 FOR UPDATE 대기자가 보여야 지점 도달, 아니면 `inconclusive` |
| A4 자정 경계 (2026-11-12 까지는 「재전송 기한 밖 재개」, APP-1585 로 뜻이 없어져 바꿈) | fake 시계를 다음 한국 자정 + 1초로 옮김(`/_admin/clock`) + charge `DROP_RESPONSE_AFTER_EFFECT` | PG 의 결제일자 = 전송 다음 날. 조회가 전송 날짜에서 못 찾고(404) 다음 날에서 찾음 — 승인 HTTP 1·조회 2·승인 효과 1·PAID 지급 1. 전송·승인 날짜가 같으면(자정 직전 실행) `inconclusive` |
| A5 보상 환불 | charge HOLD 동안 결제자 나가기 → release | attempt SUCCEEDED·지급 0·COMPENSATION 환불 SUCCEEDED·승인 HTTP 1·승인 1·취소 1·구독 FREE |
| B1 같은 명령 중복 | 같은 requestKey 로 setup 생성 10 동시 + complete 10 동시 | setup·cycle·attempt 1, 승인 HTTP 1·승인 1, fake 빌링키 1·등록 확인 HTTP 1 |
| R1 대사가 복구를 이어받음 | charge 유실 + find 500 네 번(조회 한 번이 전송 날짜·다음 날 두 요청이라 복구 두 번 = 세대 3 → 복구 한도 3 → 수동 확인), 그때까지 거래 목록 500 → 풂 | 대사가 확정: 승인 HTTP 1·승인 효과 1·PAID 지급 1, 원격 행 `APPLIED/EFFECT_APPLIED`. 수동 확인 때 find HTTP 4 |
| G1 갱신 승인 응답 유실 | 정상 첫 구매 → 기간을 한 달 앞으로 옮김(아래) → 갱신 tick 이 회차·시도를 엶 → charge `DROP_RESPONSE_AFTER_EFFECT` | 갱신 승인 HTTP 1·조회 1 이상·갱신 승인 효과 1(주문번호별 장부로 첫 구매와 가름), 갱신 회차·시도 각 1. UNKNOWN 을 본 직후 `GET /v1/workspaces/{id}/billing` 이 `ACTIVE`·`RENEWAL_PENDING`, 확정 뒤 `ACTIVE`·`PAID`·예정 기간. 구독 ACTIVE·종료 알림 0. 찍은 뒤 시도가 이미 확정이면 `inconclusive` |
| G2 갱신 확정 거절 | G1 과 같은 시드, 첫 승인 뒤 fake 장부의 그 빌링키를 거절 카드로 바꿈 | 갱신 승인 HTTP 1·효과 0, 회차 ABANDONED·RENEWAL_PENDING REVOKED, 구독 `ENDED/UNPAID`, 요금제 조회 `ENDED`·`UNPAID`·`FREE`, `SUBSCRIPTION_ENDED_UNPAID` 알림 ADMIN 마다 1(2건), 빌링키 삭제 HTTP 1 |
| R2 외부 전액 취소 | fake `/_admin/external-cancel` 로 우리 서버를 거치지 않은 취소 | 우리 취소 HTTP 0·승인 HTTP 1·취소 효과 1·활성 PAID 지급 0·구독 ENDED/REFUNDED·RECONCILIATION 환불 |
| C1 PG 연결 거부 뒤 회복 (APP-1585) | 정상 첫 구매 → fake 프로세스 SIGKILL(포트 닫힘) → 기간을 옮겨 갱신 → 「보내지 못했음」 두 번 관측 → 같은 포트·sqlite 로 fake 재기동 | 갱신 시도가 UNKNOWN 을 거치지 않고 PENDING 으로 되돌아갔다가 같은 시도로 승인: PG 가 받은 갱신 승인 HTTP 1·갱신 승인 효과 1·승인 합계 2·PAID 지급 2, 갱신 회차 `PAID`·시도 1 |
| K1 거절 뒤 같은 카드로 다시 등록 (APP-1585) | 같은 `card` 로 두 번 등록: 첫 번째는 거절 카드(첫 승인 확정 거절 → 그 키의 삭제 의도), 두 번째는 승인 카드. 복구 tick 20초 | fake 빌링키 1(같은 카드 = 같은 키), 시도 `FAILED`·`SUCCEEDED`, 승인 효과 1·승인 HTTP 2, 구독 ACTIVE, 수단 `REVOKED`(암호문 없음)·`ACTIVE`, **빌링키 삭제 HTTP 0**(삭제 worker 가 살아 있는 수단을 보고 의도만 닫음, 로그 `결제 빌링키 삭제 건너뜀`) |
| K2 두 공간이 같은 카드 (APP-1585) | 두 공간이 같은 `card` 로 구매 → 첫 공간 해지 예약 + 기간 이동으로 종료 → 둘째 공간 기간 이동으로 갱신 → 둘째 공간도 종료 | fake 빌링키 1, 첫 공간이 끝난 뒤 빌링키 삭제 HTTP 0, 둘째 공간 갱신 승인 HTTP 1·효과 1·회차 `PAID`, 승인 효과 합계 3, 둘째 공간까지 끝나면 삭제 HTTP 1·fake 에 남은 키 0 |

G1·G2·C1·K2 는 `billing.tick.renew-interval=PT1S` 로 갱신 tick 을 짧게 둡니다. 갱신 때는 앱 시계를 돌리지 않고 DB 를 직접 고칩니다 —
서울 시간대에서 `billing_subscriptions.current_period_start/end`, 구매 cycle 의 `period_start/end`, 첫 PAID 지급의 `starts_at/ends_at` 을
`- interval '1 month'` 합니다(SQL 원문은 manifest `inputs.periodShift`, K2 는 같은 SQL 을 공간 하나에만). 예정 기간 = 원래 첫 기간이라 결과 TX 의 「바로 앞 기간」 검사와 맞고,
옛 PAID 지급이 갱신을 기다리는 동안 Pro 를 주지 않습니다. anchor 일이 29~31 인 날에는 앞 달 말일로 당겨져 어긋날 수 있습니다.

R1·R2 는 `billing.collection.interval=PT1S`(첫 회 `initial-delay=PT1S`, 분류·적용 `apply-interval=PT1S`)로 **앱이 스스로** 거래를 수집합니다.
운영 기본은 하루 한 번(첫 회 5분 뒤)이고, A·B 시나리오는 그 기본값이라 실행 중에 수집이 돌지 않습니다(실행이 5분 안에 끝나면).

`manifest.json`: **실행 시작 때 고정한** 코드 SHA(`codeSha`)·작업 트리 dirty·실제 argv·`skipBuild`·실행한 jar 복사본의 SHA-256(`jarSha256`),
runId·주입·예상·실제(DB 요약, fake 장부의 **HTTP 요청 수**와 **금전 효과 수**를 따로)·판정·`reachedTarget`·
하네스 monotonic 경과 시간·타임라인·로그 비밀값 검사(state·billingKey·시크릿의 실제 값과 패턴 `bk_`·`state=` 출현 수)·한계.
판정은 `fail`(오류·검사 불일치·**로그 비밀값/패턴 1건 이상**) → `inconclusive`(검사는 맞지만 노린 지점 미도달, A3) → `pass` 순입니다.
`--skip-build` 로 돌린 실행은 jar 가 `codeSha` 에서 빌드됐다는 보장이 없으니 `jarSha256` 로 대조합니다.
`firstRunPassed` 는 사람이 `--first-run yes|no` 로 적는 값입니다(처음부터 통과한 방어 설계인지, 고친 뒤 통과인지).

## 2026-11-11 실행

| runId | 판정 | 처음부터 통과 | 비고 |
|---|---|---|---|
| `A1-20261111T092559Z-c1a49a` | fail | — | 수정 전(b280c60c): 조회로 SUCCEEDED 된 시도에 `errorCode=PG_RESULT_UNKNOWN` 이 남음 |
| `A1-20261111T092828Z-03c595` | pass | 아니오 | 수정 뒤(4115cfdd). 승인 HTTP 1·조회 1·승인 효과 1 |
| `A2-20261111T093259Z-d2b3ca` | pass | 예 | 죽인 순간 PROCESSING(세대 1) → 재기동 뒤 같은 attempt 가 조회로 SUCCEEDED(세대 2) |
| `A3-20261111T093330Z-b81a08` | pass | 예 | **의도 지점 미재현**: 죽인 순간 이미 SUCCEEDED(결과 TX 가 응답 뒤 수 ms 안에 커밋). A2 로 갈음 |
| `A4-20261111T093000Z-231602` | pass | 예 | 승인 HTTP 1(재전송 0)·조회 3·승인 효과 1 |
| `A5-20261111T093055Z-e1f634` | pass | 예 | 승인 1·취소 HTTP 1·취소 효과 1, COMPENSATION SUCCEEDED, 지급 0, 구독 FREE |
| `B1-20261111T093112Z-0a9e30` | pass | 예 | 생성 201×1·200×9, complete 202×10, setup·cycle·attempt·승인·발급 각 1 |

### 세 갈래 통합 뒤 재실행 (`8df610aa`, 2026-11-11)

어댑터 결과 분류(APP-1558)·삭제 정산(APP-1562)을 합치고 fake 어댑터가 `merchantScope` 를 선언한 커밋에서 `all` 을 다시 돌렸습니다.
수정 전(41c572b1 위에 어댑터 선언 없음)이었다면 구매 시작이 `BILLING_NOT_AVAILABLE` 이라 여섯 모두 시작하지 못했을 자리입니다(실행하지 않음, 시험으로 고정).

| runId | 판정 | 비고 |
|---|---|---|
| `A1-20261111T100735Z-24e73c` | pass | 승인 HTTP 1·조회 1·승인 효과 1, `errorCode` 없음 |
| `A2-20261111T100753Z-904979` | pass | 재기동 뒤 같은 attempt 가 조회로 SUCCEEDED(세대 2) |
| `A3-20261111T100816Z-ae22a0` | pass | 이번에도 죽인 순간 이미 SUCCEEDED(세대 1·조회 0) — 의도 지점 미재현, A2 로 갈음 |
| `A4-20261111T100840Z-a808b7` | pass | 승인 HTTP 1(재전송 0)·조회 3·세대 4 |
| `A5-20261111T100927Z-0b681f` | pass | 승인 1·취소 HTTP 1·취소 효과 1, COMPENSATION SUCCEEDED, 지급 0 |
| `B1-20261111T100940Z-8ec463` | pass | setup·cycle·attempt·승인·발급 각 1 |

### codex 리뷰 3회차 반영 뒤 재실행 (`decdfd05`, 2026-11-11)

하네스가 A3 의 지점 미도달을 `inconclusive` 로 판정하고, 실행 출처(시작 SHA·dirty·argv·jar SHA-256)와 비밀값 검사를 판정에 넣은 뒤
빌드부터 `all` 을 돌렸습니다(`skipBuild=false`, 작업 트리 깨끗, jar `6092de30339d…`). **위 두 표의 A3 `pass` 는 지금 규칙이면
`inconclusive` 입니다** — 두 번 모두 죽인 순간 이미 SUCCEEDED 였습니다. 결과 TX 직전 종료는 **아직 한 번도 재현하지 못했습니다.**

| runId | 판정 | HTTP 요청(발급·승인·조회·취소) | 금전 효과(승인·취소) | 비고 |
|---|---|---|---|---|
| `A1-20261111T104151Z-3f4769` | pass | 1·1·1·0 | 1·0 | UNKNOWN → 조회로 SUCCEEDED |
| `A2-20261111T104211Z-0be83d` | pass | 1·1·1·0 | 1·0 | 죽인 순간 PROCESSING(세대 1) → 재기동 뒤 같은 attempt SUCCEEDED(세대 2) |
| `A3-20261111T104241Z-ff5d6c` | **inconclusive** | 1·1·0·0 | 1·0 | 재현 못 함: 죽인 순간 이미 SUCCEEDED(세대 1·조회 0). 결과 검사는 맞음 |
| `A4-20261111T104305Z-2cc196` | pass | 1·1·3·0 | 1·0 | 승인 재전송 0 |
| `A5-20261111T104353Z-82753f` | pass | 1·1·0·1 | 1·1 | COMPENSATION SUCCEEDED, 지급 0, 구독 FREE |
| `B1-20261111T104405Z-9b5000` | pass | 1·1·0·0 | 1·0 | setup·cycle·attempt·승인·발급 각 1 |

여섯 실행 모두 로그 비밀값·패턴 0건입니다.

### 집행 목록 축소·거래 수집 단순화 뒤 재실행 (`6f3ca523`, 2026-11-11)

APP-1582 의 두 구조 단순화(집행 목록은 새 시작만, 거래 수집은 하루 한 번 통째 읽기) 뒤 빌드부터 `all` 을 돌렸습니다(`skipBuild=false`,
작업 트리 깨끗, jar `1fc2710aba96…`). R1·R2 는 psql 로 scan 을 넣지 않고 앱이 스스로 수집합니다.

| runId | 판정 | HTTP 요청(발급·승인·조회·취소·거래 목록) | 금전 효과(승인·취소) | 비고 |
|---|---|---|---|---|
| `A1-20261111T135547Z-909349` | pass | 1·1·1·0·0 | 1·0 | UNKNOWN → 조회로 SUCCEEDED |
| `A2-20261111T135612Z-25768c` | pass | 1·1·1·0·0 | 1·0 | 재기동 뒤 같은 attempt SUCCEEDED |
| `A3-20261111T135654Z-3e9167` | pass | 1·1·1·0·0 | 1·0 | **처음으로 지점 도달**: 죽인 순간 PROCESSING(세대 1, 효과 뒤 1502ms) → 재기동 뒤 조회로 SUCCEEDED(세대 2). 응답 직후·결과 TX 커밋 전에 죽인 것은 타이밍이 맞은 것이라 다시 돌리면 놓칠 수 있다 |
| `A4-20261111T135727Z-7ae06c` | pass | 1·1·3·0·0 | 1·0 | 승인 재전송 0 |
| `A5-20261111T135819Z-bfa872` | pass | 1·1·0·1·0 | 1·1 | COMPENSATION SUCCEEDED, 지급 0 |
| `B1-20261111T135844Z-a6f5e5` | pass | 1·1·0·0·0 | 1·0 | setup·cycle·attempt·승인·발급 각 1 |
| `R1-20261111T135917Z-edb8a6` | pass | 1·1·3·0·18 | 1·0 | 원격 행 `APPLIED/EFFECT_APPLIED`. 거래 목록 18 은 수동 확인까지 500 으로 막힌 회차들 + 푼 뒤 읽기(전에는 scan 한 번의 2) |
| `R2-20261111T135953Z-3379c4` | pass | 1·1·1·0·8 | 1·1 | 승인 행 MATCHED, 취소 행 `APPLIED/EFFECT_APPLIED`, 우리 취소 요청 0. 거래 목록 8 은 1초마다 스스로 읽은 회차들(전에는 2) |

여덟 실행 모두 로그 비밀값·패턴 0건입니다.

### 거절 즉시 종료·재결제 삭제·집행 목록 `*` 뒤 재실행 (`01bcafb5`, 2026-11-11)

2026-11-11 결정(D01 2~4번: 확정 거절은 회차를 닫고 카드를 지움, 미납 유예·재결제 삭제, Free root 를 계약 없이 열기, `*`) 뒤 빌드부터
`all` 을 돌렸습니다(`skipBuild=false`, 작업 트리 깨끗, jar `0477ef37439a…`). 여덟 시나리오는 첫 구매·대사 흐름이고 거절을 다루지
않아 판정 규칙을 바꾸지 않았습니다.

| runId | 판정 | HTTP 요청(발급·승인·조회·취소·거래 목록) | 금전 효과(승인·취소) | 비고 |
|---|---|---|---|---|
| `A1-20261111T150104Z-89dd0c` | pass | 1·1·1·0·0 | 1·0 | UNKNOWN → 조회로 SUCCEEDED |
| `A2-20261111T150123Z-e71d91` | pass | 1·1·1·0·0 | 1·0 | 재기동 뒤 같은 attempt SUCCEEDED |
| `A3-20261111T150147Z-316f0e` | **inconclusive** | 1·1·0·0·0 | 1·0 | 이번에는 지점 미도달(죽인 순간 이미 SUCCEEDED). 결과 검사는 맞음 — 타이밍 의존은 위 `6f3ca523` 실행의 비고와 같다 |
| `A4-20261111T150213Z-083283` | pass | 1·1·3·0·0 | 1·0 | 승인 재전송 0 |
| `A5-20261111T150301Z-6969c4` | pass | 1·1·0·1·0 | 1·1 | COMPENSATION SUCCEEDED, 지급 0 |
| `B1-20261111T150315Z-2a5deb` | pass | 1·1·0·0·0 | 1·0 | setup·cycle·attempt·승인·발급 각 1 |
| `R1-20261111T150332Z-4f7ce3` | pass | 1·1·3·0·18 | 1·0 | 원격 행 `APPLIED/EFFECT_APPLIED` |
| `R2-20261111T150401Z-d538a9` | pass | 1·1·1·0·6 | 1·1 | 외부 전액 취소를 대사가 반영, 우리 취소 요청 0 |
| `A3-20261111T151710Z-335104` | pass | 1·1·1·0·0 | 1·0 | A3 만 다시 돌림(`2db613ad`, 전체 빌드 뒤 `--skip-build`, 작업 트리 깨끗, 같은 jar). 지점 도달: 죽인 순간 PROCESSING(세대 1) → 재기동 뒤 조회로 SUCCEEDED(세대 2) |

여덟 실행 모두 로그 비밀값·패턴 0건입니다.

### 리뷰 지적·판매 전 수정 반영 뒤 재실행 (`eb72fd63`, 2026-11-12)

운영자 환불 입구 404 순서·지난 기간 환불의 갱신 유지·갱신 금액을 직전 결제 회차에서 읽음·prod 에서 fake 어댑터 거절·수동 확인 중 해지 예약
허용 뒤, 전체 빌드(시험 4,659 · 실패 0) 다음 `all --skip-build` 를 돌렸습니다(작업 트리 깨끗, jar `3606d105ba42…`). 여덟 시나리오는 첫 구매·대사
흐름이라 판정 규칙을 바꾸지 않았습니다. A3 의 재실행은 앞 실행의 증거를 커밋한 뒤라 `codeSha` 가 증거 커밋이고 코드·jar 는 같습니다.

| runId | 판정 | HTTP 요청(발급·승인·조회·취소·거래 목록) | 금전 효과(승인·취소) | 비고 |
|---|---|---|---|---|
| `A1-20261111T154134Z-79c0f3` | pass | 1·1·1·0·0 | 1·0 | UNKNOWN → 조회로 SUCCEEDED |
| `A2-20261111T154155Z-fd1948` | pass | 1·1·1·0·0 | 1·0 | 재기동 뒤 같은 attempt SUCCEEDED |
| `A3-20261111T154227Z-2ac946` | **inconclusive** | 1·1·0·0·0 | 1·0 | 지점 미도달(죽인 순간 이미 SUCCEEDED). 결과 검사는 맞음 |
| `A4-20261111T154256Z-e56690` | pass | 1·1·3·0·0 | 1·0 | 승인 재전송 0 |
| `A5-20261111T154345Z-469f34` | pass | 1·1·0·1·0 | 1·1 | COMPENSATION SUCCEEDED, 지급 0 |
| `B1-20261111T154404Z-035feb` | pass | 1·1·0·0·0 | 1·0 | setup·cycle·attempt·승인·발급 각 1 |
| `R1-20261111T154424Z-020c66` | pass | 1·1·3·0·18 | 1·0 | 원격 행 `APPLIED/EFFECT_APPLIED` |
| `R2-20261111T154453Z-bf40ea` | pass | 1·1·1·0·8 | 1·1 | 외부 전액 취소를 대사가 반영, 우리 취소 요청 0 |
| `A3-20261111T154539Z-e8d1a7` | inconclusive | 1·1·0·0·0 | 1·0 | A3 재실행 1/5, 죽인 순간 SUCCEEDED |
| `A3-20261111T154606Z-ad5959` | inconclusive | 1·1·0·0·0 | 1·0 | 재실행 2/5, 같음 |
| `A3-20261111T154636Z-60c286` | inconclusive | 1·1·0·0·0 | 1·0 | 재실행 3/5, 같음 |
| `A3-20261111T154709Z-d7d92a` | inconclusive | 1·1·0·0·0 | 1·0 | 재실행 4/5, 같음 |
| `A3-20261111T154740Z-e56419` | inconclusive | 1·1·0·0·0 | 1·0 | 재실행 5/5, 같음. 여섯 번 모두 결과 검사(시도 1·승인 1·PAID 지급 1)는 맞았고 지점에는 닿지 못했다 |

열세 실행 모두 로그 비밀값·패턴 0건입니다.

### 갱신 시나리오(G1·G2)·A3 잠금 방식 뒤 재실행 (`58c4f651`, 2026-11-12)

갱신 승인 응답 유실(G1)·갱신 확정 거절(G2)을 더하고, A3 를 「응답 뒤 1.5초에 죽이기」에서 「하네스가 구독 행을 잠가 결과 TX 를 붙든 채 죽이기」로
바꾼 뒤 빌드부터 `all` 을 돌렸습니다(`skipBuild=false`, 작업 트리 깨끗, jar `b898336abcad…`, 제품 코드는 `ca29e86d` 그대로). 이어 증거를 커밋한
`0928f05c` 에서 같은 jar 로 A3 만 다섯 번 더 돌렸습니다(`--skip-build`, 작업 트리 깨끗). HTTP 요청 열에 빌링키 삭제를 더했습니다.

| runId | 판정 | HTTP 요청(발급·승인·조회·취소·거래 목록·키 삭제) | 금전 효과(승인·취소) | 비고 |
|---|---|---|---|---|
| `A1-20261111T222148Z-f3ddc1` | pass | 1·1·1·0·0·0 | 1·0 | UNKNOWN → 조회로 SUCCEEDED |
| `A2-20261111T222215Z-1d3ce7` | pass | 1·1·1·0·0·0 | 1·0 | 재기동 뒤 같은 attempt SUCCEEDED |
| `A3-20261111T222253Z-a4b588` | pass | 1·1·1·0·0·0 | 1·0 | 지점 도달: 결과 TX 가 `billing_subscriptions` FOR UPDATE 에서 대기 중 SIGKILL, 죽인 순간·잠금을 푼 뒤 PROCESSING → 재기동 뒤 조회로 SUCCEEDED |
| `A4-20261111T222329Z-c455b4` | pass | 1·1·3·0·0·0 | 1·0 | 승인 재전송 0 |
| `A5-20261111T222428Z-2afdb6` | pass | 1·1·0·1·0·0 | 1·1 | COMPENSATION SUCCEEDED, 지급 0 |
| `B1-20261111T222448Z-cca187` | pass | 1·1·0·0·0·0 | 1·0 | setup·cycle·attempt·승인·발급 각 1 |
| `R1-20261111T222512Z-fb3a76` | pass | 1·1·3·0·18·0 | 1·0 | 원격 행 `APPLIED/EFFECT_APPLIED` |
| `R2-20261111T222545Z-492767` | pass | 1·1·1·0·6·1 | 1·1 | 외부 전액 취소를 대사가 반영, 우리 취소 요청 0. 구독 종료라 빌링키 삭제 1 |
| `G1-20261111T222612Z-7f3119` | pass | 1·2·1·0·0·0 | 2·0 | 갱신 주문: 승인 1·조회 1·효과 1. 불명 구간 조회 `ACTIVE`·`GRACE`(읽은 뒤에도 UNKNOWN), 확정 뒤 `ACTIVE`·`PAID`·예정 기간, 종료 알림 0 |
| `G2-20261111T222643Z-b1cd78` | pass | 1·2·0·0·0·1 | 1·0 | 갱신 승인 403 거절: 회차 ABANDONED·GRACE REVOKED·`ENDED/UNPAID`·요금제 `FREE`, 종료 알림 ADMIN 2명에 1건씩, 빌링키 삭제 1 |
| `A3-20261111T222743Z-c3aa05` | pass | 1·1·1·0·0·0 | 1·0 | A3 재실행 1/5, 지점 도달 |
| `A3-20261111T222823Z-0ddc55` | pass | 1·1·1·0·0·0 | 1·0 | 2/5, 지점 도달 |
| `A3-20261111T222902Z-e2d115` | pass | 1·1·1·0·0·0 | 1·0 | 3/5, 지점 도달 |
| `A3-20261111T222941Z-f2014e` | pass | 1·1·1·0·0·0 | 1·0 | 4/5, 지점 도달 |
| `A3-20261111T223020Z-68337e` | pass | 1·1·1·0·0·0 | 1·0 | 5/5, 지점 도달. 여섯 번 모두 잠금 대기자는 구독 FOR UPDATE 하나였다 |

열다섯 실행 모두 로그 비밀값·패턴 0건입니다. A3 의 대기자가 결과 TX 라는 것은 쿼리 모양과 시점(HOLD 를 푼 직후)으로 짐작합니다 — 같은 행을 잠그는
다른 tick 이 그 순간 줄 섰을 가능성은 배제하지 않았습니다.

한계: fake 는 실제 PG 의 재시도·멱등 계약을 증명하지 않습니다. fake 어댑터 읽기 타임아웃(10s) 안에 HOLD 를 풀어야 A5 가 의도한 경로로 갑니다.

### 운영 명령·지표·하네스 변경을 합친 뒤 (2026-11-12, `1b4b75ca`)

운영자 확정 명령(APP-1576)·결제 지표(APP-1575)·이 하네스의 갱신 시나리오와 A3 잠금 방식을 한 브랜치로 합친 커밋에서 전체 빌드(시험 4,681 ·
실패 0) 뒤 `all --skip-build` 를 돌렸습니다(작업 트리 깨끗, jar `8265a91094ab…`). 열 시나리오 모두 pass 이고 모두 노린 지점에 닿았으며 로그 비밀값은
0건입니다. 요청·효과 수는 바로 위 표와 같은 시나리오 정의에서 나온 값이라 다시 적지 않고, 판정만 적습니다.

| runId | 판정 | 지점 도달 |
|---|---|---|
| `A1-20261111T224822Z-470746` | pass | 예 |
| `A2-20261111T224839Z-5f970e` | pass | 예 |
| `A3-20261111T224905Z-e3d522` | pass | 예 |
| `A4-20261111T224932Z-4e3385` | pass | 예 |
| `A5-20261111T225020Z-ef405f` | pass | 예 |
| `B1-20261111T225039Z-9d85f4` | pass | 예 |
| `G1-20261111T225149Z-634bf7` | pass | 예 |
| `G2-20261111T225213Z-9bdd74` | pass | 예 |
| `R1-20261111T225100Z-b39201` | pass | 예 |
| `R2-20261111T225130Z-442e6b` | pass | 예 |

### 계약 정리·집행 목록·대기 중 해지 뒤 (2026-11-12, `98ff7be2`)

닿지 않는 값·토스 어댑터 삭제, 이름 변경(`RENEWAL_PENDING`·`OPERATOR`), 집행 목록 뜻 축소, 갱신 대기 중 해지를 담은 커밋에서 전체 빌드(시험 4,658 · 실패 0)
뒤 `all --skip-build` 를 돌렸습니다(작업 트리 깨끗, jar `d07675bed05a…`). 마이그레이션 내용을 고쳐 썼으므로 하네스 DB 는 실행마다 새로 만듭니다.

| 실행 | 판정 | 지점 도달 | 비고 |
|---|---|---|---|
| `A1-20261112T001532Z-02f081` … `G2-20261112T001932Z-70f9b0`(열 개) | 열 모두 pass | 열 모두 예 | 로그 비밀값·패턴 0건. G1 불명 구간 조회는 `ACTIVE`·`RENEWAL_PENDING` |

### 승인 한 번만·조회 열쇠 주문번호+날짜 뒤 (2026-11-12, APP-1585, `978c0201`)

PG 경계를 페이플 모양으로 바꾼 첫 묶음(2a: 승인은 시도마다 한 번, 보내지 못했음 되돌림, 조회·취소는 주문번호 + 시각, 취소는 조회해서 아직이면 다시 보냄,
fake 는 멱등키 없음·같은 주문번호 거절·날짜가 맞아야 찾음) 뒤 전체 빌드(시험 통과) 다음 `all` 을 빌드부터 돌렸습니다(작업 트리 깨끗, jar `d0f0d7514fd3…`).
R1 이 수동 확인 전에 복구가 확정해 시간 초과(fail)했고 — 조회 한 번이 두 날짜를 보며 주입한 조회 장애 둘을 한 번에 썼다 — 하네스만 고친 `ab8723b6` 에서
같은 jar 로 R1 을 다시 돌렸습니다(`--skip-build`). HTTP 요청 열에 키 삭제를 더한 앞 표와 같은 순서입니다.

| runId | 판정 | HTTP 요청(발급·승인·조회·취소·거래 목록·키 삭제) | 금전 효과(승인·취소) | 비고 |
|---|---|---|---|---|
| `A1-20261112T004941Z-848bd6` | pass | 1·1·1·0·0·0 | 1·0 | UNKNOWN → 조회로만 SUCCEEDED |
| `A2-20261112T005001Z-9ff06a` | pass | 1·1·1·0·0·0 | 1·0 | 재기동 뒤 같은 attempt 를 조회로 확정, 승인 재전송 0 |
| `A3-20261112T005029Z-9f71c9` | pass | 1·1·1·0·0·0 | 1·0 | 지점 도달(결과 TX 가 구독 잠금 대기 중 SIGKILL) |
| `A4-20261112T005059Z-337844` | pass | 1·1·2·0·0·0 | 1·0 | **자정 경계**: 전송 20261112·승인 20261113, 조회가 전송 날짜 404 → 다음 날 200 |
| `A5-20261112T005118Z-d4a99e` | pass | 1·1·0·1·0·0 | 1·1 | COMPENSATION SUCCEEDED, 지급 0 |
| `B1-20261112T005135Z-01cdf0` | pass | 1·1·0·0·0·0 | 1·0 | setup·cycle·attempt·승인·발급 각 1 |
| `R1-20261112T005155Z-d921f8` | **fail** | 1·1·3·0·59·0 | 1·0 | 하네스 결함: 장애 둘이 첫 복구에서 소진, 둘째 복구가 바로 확정해 수동 확인 대기 시간 초과. 돈 쪽 결과(승인 1·효과 1·SUCCEEDED)는 맞음 |
| `R1-20261112T005531Z-7a0314` | pass | 1·1·5·0·18·0 | 1·0 | 장애 넷으로 고친 뒤. 수동 확인 때 조회 4, 원격 행 `APPLIED/EFFECT_APPLIED` |
| `R2-20261112T005310Z-202bd9` | pass | 1·1·1·0·6·1 | 1·1 | 외부 전액 취소를 대사가 반영, 우리 취소 요청 0 |
| `G1-20261112T005330Z-2ca497` | pass | 1·2·1·0·0·0 | 2·0 | 갱신 주문: 승인 1·조회 1·효과 1, 불명 구간 `ACTIVE`·`RENEWAL_PENDING` |
| `G2-20261112T005354Z-afeb09` | pass | 1·2·0·0·0·1 | 1·0 | 갱신 거절 → `ENDED/UNPAID`, 키 삭제 1 |
| `C1-20261112T005416Z-ee8688` | pass | 1·2·0·0·0·0 | 2·0 | **연결 거부 뒤 회복**: fake 가 죽은 동안 보내지 못했음 2번(시도 PENDING·전송 기록 없음) → 재기동 뒤 같은 갱신 시도 승인. PG 가 받은 갱신 승인 1·효과 1, UNKNOWN 0 |

열두 실행 모두 로그 비밀값·패턴 0건입니다.
