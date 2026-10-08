# 아키텍처 규칙 최종 대조 — 검증 시나리오 전체 실행 · 롤백 리허설 · 브랜치 리베이스 — 수행 기록

- 이슈: APP-956 (PRO-57-I47). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I47-final-rules-and-operations-check.md`, 같은 폴더 위 `docs/qa.md`(Q1~Q18)·`architecture.md`·`risks.md`
- 대상: 프로젝트 브랜치 `646820de`([APP-979] #421) 위의 `feat-app-956-final-check`. 이동 전 비교 기준 = `origin/dev` = `c0c98a8a`([APP-942] #360, 프로젝트 시작 커밋)
- **코드·테스트·계약은 바꾸지 않았다.** 바뀐 것은 이 폴더(문서·스크립트·기록)와 `harness/rules/testing.md` 두 줄이다

이 폴더: `qa-results.md`(Q1~Q18 기록표) · `rollback-rehearsal.md`(Q9) · `commands.md`(명령 기록) · 스크립트 `doc-paths.py`·`rule-violation.sh`·`q7.init.gradle`·`rehearse.sh` · `evidence/`(원문 출력).

## 완료 기준 6개별 증거

| # | 기준 | 증거 |
|---|---|---|
| 1 | `settings.gradle.kts` 의 모듈 이름이 `AGENTS.md`·`architecture.md` 의 디렉터리 경로와 일치하고 경로가 실제로 존재한다(명령 기록) | `doc-paths.py` §1: core·persistence·infra·api·realtime 다섯 모두 `<모듈>/build.gradle.kts`·`<모듈>/src` 존재, `AGENTS.md` 의 `` `<모듈>/` ``·`architecture.md` 의 `` `<모듈>` `` 에 적힘. 출력 `evidence/doc-paths.out`, 명령은 `commands.md` §1 |
| 2 | `AGENTS.md`·`harness/` 의 경로 표기가 실제 구조와 일치 — 문서가 가리키는 경로가 모두 존재하고 존재하는 모듈 폴더가 모두 문서에 있다 | `doc-paths.py` §2·§3: 경로 표기 191건 중 없는 것 0건(생성물·외부 레포·브랜치 이름 22건은 이유와 함께 외부로 분류), `build.gradle.kts` 를 가진 최상위 폴더 중 문서에 없는 모듈 0(`build-logic` 은 `includeBuild`). 반대 방향: 모듈별 추적 소스 세트를 `AGENTS.md` 경로 표와 손으로 맞춤. **이 대조가 어긋남 하나를 잡아 고쳤다**(아래) |
| 3 | `docs/qa.md` 시나리오가 모두 통과로 기록 | `qa-results.md` — Q1~Q18 전부 통과. 통과에 단서가 붙은 것(Q2 순서 뒤바뀜, Q7 루트 플러그인, Q12 asyncapi CLI, Q14 빈 +27 설명)을 숨기지 않고 적었다 |
| 4 | 롤백 리허설 기록이 있고 두 점검의 결과가 기준선과 같다 | `rollback-rehearsal.md`: 이전→최종→이전→최종 4단계, 헬스·컨테이너 안 `curl -fsS`·WebSocket(401/101/CONNECTED)·Flyway(81개, 체크섬 목록 md5 동일)·ERROR 0 모두 같음. lab·ECS·실제 AWS 는 못 함(명시) |
| 5 | 시작 커밋 이후 `.github`·`deploy` 변경이 소스 위치를 가리키는 줄에 한정되고 jar 이름·위치·단계 구성은 같다 | `git diff c0c98a8a..HEAD -- .github deploy`: 파일 둘뿐. `ci.yml` 한 줄(`ls src/main/resources/db/migration` → `ls persistence/src/main/resources/db/migration`), `deploy/app/Dockerfile` 은 builder 의 `COPY gradlew .`·`COPY gradle ./gradle`·`COPY settings.gradle.kts build.gradle.kts ./`·`COPY src ./src` 네 줄이 `COPY . .` 한 줄로(주석 포함 +6/−4). `FROM`/`RUN`/`ADD`/`ENV`/`ENTRYPOINT` 줄을 뽑아 diff 하면 위 COPY 한 곳뿐이다 — 단계 구성·베이스 이미지·jar 이름(`heymoa-server-0.0.1-SNAPSHOT.jar`)·`prebuilt`/`runtime` 타깃 그대로. `ci.yml` 의 jar 업·다운로드 경로도 그대로. (참고: `.dockerignore` 도 `**/build` 등으로 바뀌었으나 이슈의 pathspec 밖이고 빌드 컨텍스트 정의로 COPY 일반화의 짝이다) |
| 6 | 프로젝트 브랜치가 `dev` 위로 충돌 없이 rebase 되고 rebase 뒤 `./gradlew spotlessCheck build` 통과 | 아래 「rebase」: `dev` 는 시작 커밋에서 움직이지 않았다(`HEAD..origin/dev` 0, `origin/dev..HEAD` 61, merge-base = `origin/dev`) → rebase 변경 없음. 마이그레이션 81개는 모두 rename(100%)이고 옛 경로에 파일이 없다. 커밋 뒤 HEAD 에서 `rm -rf build/kspCaches */build/kspCaches` 후 `clean spotlessCheck build` BUILD SUCCESSFUL(3m59s, 3072건·실패 0, 첫 빌드와 테스트 목록 `cmp` 동일), 기준선 대조 통과 |

## 순서와 한 일

1. **문서 대조**: 위 1·2. 규칙 문서를 다시 읽고(`AGENTS.md`·`architecture.md`·`modules.md`·`testing.md`·`data-migration.md`·`docs-layout.md`·`api-contract.md`·`pr-flow`·`code-review`) 현재 구조와 문장 단위로 맞췄다.
2. **전체 build 와 기준선**: `clean spotlessCheck build` → `test-results.sh compare` → `listeners.sh` → `inventory.sh` → `contract.sh`(두 번째 build 도 같은 결과).
3. **Q 시나리오**: `qa-results.md`.
4. **롤백 리허설**: `rollback-rehearsal.md`.
5. **`.github`·`deploy` diff**, **rebase 확인**.
6. 마지막에 `rm -rf build/kspCaches */build/kspCaches` 후 `clean spotlessCheck build` 를 다시 돌렸다(최종 트리).

## 고친 것

`harness/rules/testing.md` 「조립 모듈(루트) `src/test/` 에 남는 것」 두 줄. 이동이 끝났는데 이동을 미래형으로 적고 있었다.

| 전 | 후 |
|---|---|
| 「계약 파일을 읽는 테스트는 api·realtime 이동 때 옮깁니다」 | 계약을 만들거나 읽는 테스트(`*DocsTest`·`AsyncApi*`)는 이미 `api`·`realtime` 으로 옮겨져 있다 |
| 「대상이 api·realtime·infra에 있는 단위 테스트 — 그 모듈의 이동 이슈가 옮깁니다」 | 대상이 `api`·`realtime` 에 있는 옛 단위 테스트는 모듈 이동 때 소스만 옮겨져 루트에 남았다. 새로 쓰는 것은 대상 모듈에 둔다 |

근거: 루트 `src/test` 에는 대상이 `api` 에 있는 단위 테스트가 지금도 남아 있고(`AgentChatStreamPumpTest`·`MdcRequestFilterTest` 등) 그것을 옮기는 이슈는 이 프로젝트에 없었다(I36 은 계약 생성·`*DocsTest` 집계만 옮겼다 — APP-965 plan). 「범위 밖」으로 둔 것이 아니라 문서가 틀린 것이라 현재 사실로 고쳤다.

그 밖의 문서는 어긋남이 없어 건드리지 않았다(`AGENTS.md`·`architecture.md`·`modules.md`·`data-migration.md`·`docs-layout.md`·`api-contract.md`).

## 발견 (고치지 않은 것)

1. **독립된 두 리스너의 실행 순서가 `dev` 와 반대다**(Q2): `TranscriptAnalysisRunCompletedEvent` 의 `RequestMeetingAnalysisOnMeetingSettled#onRunCompleted` 와 `TranscriptAnalysisPublishScheduler#onRunCompleted`. 둘 다 `@Order` 없는 AFTER_COMMIT 리스너라 빈 등록 순서(모듈 jar 로 갈린 스캔 순서)가 바뀌었다. 서로의 결과를 쓰지 않아 동작 영향은 없다고 판단. 코드 불변이라 고치지 않음. 한쪽이 다른 쪽에 기대는 변경이 생기면 `@Order` 가 필요하다.
2. **`origin/dev` 의 `deploy/app/Dockerfile` 은 `gradle.properties` 를 복사하지 않아 이 환경(Docker VM 8GB)에서 소스 빌드가 `compileKotlin` OOM 으로 죽는다**(롤백 리허설). 이 브랜치의 `COPY . .` 가 해결하므로 병합되면 사라지는 문제다. `dev` 에서 이미지를 소스로 굽는 경로(로컬·lab·compose.pair)는 이 브랜치가 병합되기 전까지 같은 위험이 있다 — 프로젝트와 무관하게 이미 있던 결함.
3. **루트가 `heymoa.persistence-conventions` 를 붙인다**(Q7). qa.md 는 「엔티티를 가진 모듈에만」이라고 적었다. 루트에는 엔티티가 없다. `dev` 의 루트도 같은 설정이었고 동작 영향은 없다. 정리하려면 루트 `build.gradle.kts` 7행의 플러그인을 떼고 `:test` 가 통과하는지 보는 후속이 필요하다.
4. **`inventory` 빈이 +27**(Q14). 이슈 지시문은 「영속 분리가 더한 테스트 지원 빈과 InvitationPendingHandler」만 언급했으나 실제로는 포트 구현·핸들러 11개가 더 있다(모두 이미 병합된 이슈가 더한 것, `qa-results.md` Q14 에 이슈 번호까지 추적).
5. **`listeners.sh` 가 `SRC` 없이 하위 모듈이 없는 옛 트리를 읽으면 빈 목록을 낸다**(`dev` 와 비교할 때 `SRC` 를 명시해야 했다). 스크립트는 APP-944 의 것이라 건드리지 않았고 사용법을 `commands.md` 에 적었다.

## 못 한 것

- `npx @asyncapi/cli validate asyncapi.yml` (npm 패키지 다운로드 필요, AGENTS.md 의 수동 검증)
- lab·ECS·실제 AWS 에서의 기동, SQS·S3·SES·ai 경로, `prod` 프로파일 기동
- Q15 에서 변환부의 구현체를 실제로 빼 보는 주입(자체 시험이 실패 메시지를 검증하는 것으로 갈음)

## rebase

`dev` 위로 rebase 할 내용이 없다.

```
git fetch origin
git rev-parse origin/dev                       c0c98a8acb156ec90ce988be1ed125b84fa5304b
git merge-base origin/dev HEAD                 c0c98a8acb156ec90ce988be1ed125b84fa5304b   (= origin/dev)
git log --oneline HEAD..origin/dev | wc -l     0
git log --oneline origin/dev..HEAD | wc -l     61
git merge-tree --write-tree origin/dev HEAD    충돌 없음
git diff -M --summary origin/dev..HEAD -- '*.sql'   81개 모두 rename (100%)
git ls-tree -r origin/dev --name-only -- src/main/resources/db/migration | wc -l   81   (dev 에는 옛 위치에 81개가 있다 — 정상)
ls src/main/resources/db/migration             No such file or directory
```

`dev` 에 병합할 때 이 81개는 `src/main/resources/db/migration/V…` → `persistence/src/main/resources/db/migration/V…` 의 rename 으로 처리된다. push·force push·PR·병합·Linear 변경은 하지 않았다.

## 남은 위험

- 이 이슈의 롤백 리허설은 로컬 `local` 프로파일이다. 병합 뒤 실제 배포 점검(헬스체크·로그 키·지표 이름·대시보드·알림)은 I59 의 몫이다.
- 위 발견 1 은 순서가 의미를 갖게 되는 순간 조용히 문제가 된다. `architecture.md` 의 `@Order` 기준이 막는다.
- 충돌 가능 파일: 이 이슈가 바꾼 것은 `harness/rules/testing.md` 두 줄과 새 폴더뿐이다. 형제 이슈가 같은 줄을 건드리면 `testing.md` 「조립 모듈(루트) `src/test/` 에 남는 것」 부근에서 충돌할 수 있다.
