# 외래키 인덱스 둘 — 마이그레이션 하나

- 이슈: [APP-664](https://linear.app/minswon/issue/APP-664)
- spec: docs `origin/docs/app-664/fk-indexes:projects/_미분류/APP-664/spec.md` @ `0c02a76`
- 프로젝트 브랜치: 없음 (이슈에 프로젝트가 없다)
- APP 브랜치: `feature/app-664/fk-indexes` ← `dev`
- 병합: APP → `dev` 를 PR 로, squash. PR 제목은 `[APP-664] …`. CI 가 PR 에서 같은 검증을 돈다
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | **해당 없다.** 스키마 인덱스만 늘고 API·이벤트·엔티티 매핑이 안 바뀐다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | **운영 RDS 의 `pg_stat_user_tables`·`pg_stat_user_indexes` 와 `EXPLAIN (ANALYZE, BUFFERS)` 로 잰 것이다.** 「뒤」 값은 운영 표본을 로컬 PostgreSQL 18 에 복원해 인덱스를 만든 뒤 잰 것이고, 운영 값은 배포 뒤 다시 잰다. 운영에 `idx_proposal_changes_run`·`idx_diarization_turns_job` 이름이 없는 것은 `pg_indexes` 목록에서 확인했다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | **인덱스를 읽는 코드는 바꾸지 않는다.** `ddl-auto: validate` 는 인덱스를 보지 않으므로 엔티티 검증에 안 걸린다. 최신 마이그레이션 번호는 `src/main/resources/db/migration` 의 `V2026…` 시각 번호이고 `out-of-order: true` 라 병합 순서와 무관하다. 테스트 컨텍스트는 Flyway 를 그대로 적용해 기동한다 |
| 되돌리기 | 복구 비용은 얼마인가 | **`DROP INDEX` 두 문장.** 데이터 무변경. 마이그레이션 주석에 적는다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문이 없다. `CONCURRENTLY` 를 안 쓰는 결정은 spec 「검토한 다른 안」에 있다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/resources/db/migration/V<시각>__fk_indexes_proposal_changes_diarization_turns.sql` | (신규) | `CREATE INDEX idx_proposal_changes_run ON proposal_changes (run_id)` · `CREATE INDEX idx_diarization_turns_job ON diarization_turns (diarization_job_id)`. 머리 주석에 되돌리는 문장과 받쳐 주는 조회 클래스 |

## 순서

### 1. 마이그레이션 하나

- 바꾸는 것: 위 파일. 번호는 `harness/rules/data-migration.md` 의 시각 규칙으로 생성 시각을 넣는다
- 검증: `./gradlew test --tests 'com.heymoa.diarization.*' --tests 'com.heymoa.proposal.*'` — IT 컨텍스트가 마이그레이션을 적용한 채 뜨면 통과. 로컬 Testcontainers 로그에 Flyway 가 이 버전을 적용했다는 줄이 있어야 한다
- 되돌리기: 이 커밋 revert. 이미 적용된 DB 는 주석의 `DROP INDEX` 로

## 마지막 관문

`./gradlew spotlessCheck build` 한 번. CI 가 PR 에서 같은 검증을 돈다.

## 안 하는 것

- 인용 피드의 해시 세미조인, 쓰는 질의가 없어진 인덱스 정리, Hikari 풀 크기 — spec 「범위 밖」

---

<!--
규약
- 날짜를 쓰지 않는다.
- 상태·진행률을 쓰지 않는다.
- 설계 근거를 다시 쓰지 않는다. spec 을 가리킨다.
- 이 파일은 작업 레포의 docs/issues/APP-664-fk-indexes/plan.md 에 저장한다.
-->
