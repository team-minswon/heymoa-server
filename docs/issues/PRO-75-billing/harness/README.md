# 결과 불명 복구 하네스 (APP-1557)

독립 fake PG(`../fake-pg/fake_pg.py`)와 앱 child JVM 재기동으로 결제의 「결과 불명 복구」를 재현하고 증거(`../evidence/<runId>/`)를 남깁니다.
저장소 테스트 스위트에 넣지 않습니다 — 실제 외부 프로세스·컨테이너를 부르므로 사람이 명령으로 돌립니다.

```bash
# 저장소 루트에서. Docker·Java 25 필요. bootJar 를 한 번 빌드한다
python3 -I docs/issues/PRO-75-billing/harness/harness.py all
python3 -I docs/issues/PRO-75-billing/harness/harness.py A2 A5 --skip-build   # 일부만, 이미 만든 jar 로
```

실행마다 소유하는 것: 전용 `postgres:18.4`·`valkey/valkey:9.1` 컨테이너(빈 포트, 끝나면 `docker rm -f`), fake PG 프로세스(전용 sqlite),
bootJar 복사본의 `java -jar`(local 프로필, `local-run.md` 의 환경변수, `billing.fake.enabled=true`, 집행 공간 1개, tick·lease 를 짧게).
시드(사용자 2·워크스페이스·ADMIN 멤버 2)는 psql 로 넣고 local 비밀값으로 HS256 접근 토큰을 만들어 `access_token` 쿠키로 씁니다.
원본 로그·sqlite 는 임시 폴더에만 두고 지웁니다(`--keep-tmp` 로 남길 수 있음). evidence 에는 정제한 요약만 남습니다.

| 시나리오 | 주입 | 기대 |
|---|---|---|
| A1 승인 응답 유실 | charge `DROP_RESPONSE_AFTER_EFFECT` | UNKNOWN → 조회로 SUCCEEDED. 승인 효과 1·승인 HTTP 1·PAID 지급 1 |
| A2 승인 중 앱 종료 | charge `HOLD_AFTER_EFFECT` 동안 앱 SIGKILL → release → 재기동 | 새 attempt 없음, 재기동 전후 id·orderId 같음, 승인 효과 1·지급 1 |
| A3 결과 TX 직전 종료(근사) | charge `DELAY_AFTER_EFFECT` 1.5s, 응답 직후 SIGKILL | A2 와 같음. 지점 제어는 근사(manifest `limits`) |
| A4 재전송 기한 밖 재개 | 기한 2s, charge 유실 + find 500 두 번 | 승인 HTTP 1(재전송 0), 조회 3, 최종 SUCCEEDED |
| A5 보상 환불 | charge HOLD 동안 결제자 나가기 → release | attempt SUCCEEDED·지급 0·COMPENSATION 환불 SUCCEEDED·승인 1·취소 1·구독 FREE |
| B1 같은 명령 중복 | 같은 requestKey 로 setup 생성 10 동시 + complete 10 동시 | setup·cycle·attempt 1, 승인 1, 발급 1 |

`manifest.json`: 코드 SHA·실행 명령·runId·주입·예상·실제(DB 요약, fake 장부의 **HTTP 요청 수**와 **금전 효과 수**를 따로)·판정·
하네스 monotonic 경과 시간·타임라인·로그 비밀값 검사(state·authKey·billingKey·시크릿의 실제 값과 패턴 출현 수)·한계.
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

한계: fake 는 실제 PG 의 재시도·멱등 계약을 증명하지 않습니다. fake 어댑터 읽기 타임아웃(10s) 안에 HOLD 를 풀어야 A5 가 의도한 경로로 갑니다.
