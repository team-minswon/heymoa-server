# APP-979 — 팀 구현 규칙 반영 (PRO-57 I61)

문서만 바꾸는 이슈입니다. 코드·테스트·마이그레이션·계약은 바뀌지 않습니다. 설계 근거는 docs repo
`projects/PRO-57-하나의-boot-안에서-ws와-api-경계-분리/docs/architecture.md` 에 있고 `harness/` 에는 지시만 둡니다.

## 변경 목록

| 파일 | 변경 |
|---|---|
| `harness/rules/modules.md` | **새 rule.** 모듈별 책임, 새 코드 위치 판단표, `internal`·의존성 선언·새 모듈 규칙, 모듈별 빌드 명령, 위반을 지키는 것 |
| `AGENTS.md` | rule 표에 `modules` 줄, 기술 스택 문장(Java 25·멀티 모듈), 명령어에 모듈별 빌드, 「어디에 무엇이 있나」 트리·경로 표를 최종 구조로 정리, `cd.yml`(없는 파일) → `ci.yml` `image` 잡 · `deploy.yml` |
| `harness/README.md` | rule 표에 같은 줄 |
| `harness/rules/docs-layout.md` | 문서화 테스트 안내 경로(WebSocket 쪽이 realtime 으로 옮겨져 있었다), 이슈별 plan 폴더(`docs/issues/APP-N-슬러그/plan.md`) 줄 |
| `harness/rules/architecture.md` | 없어진 파일 `realtime-owned.txt` 언급 한 줄 삭제 |
| `harness/skills/code-review/SKILL.md` | 렌즈 표에 「모듈 구조」 행 |

`.claude/rules`·`.claude/skills`·`.agents/skills` 는 `harness` 로 향한 심링크라 `harness` 쪽만 고쳤습니다.

## 범위 판단

- `architecture`(도메인 모델과 영속 매핑 분리·포트·이벤트·유스케이스), `testing`(모듈별 테스트 배치·testFixtures·경계 규칙 테스트),
  `api-contract`(DTO·계약 산출물은 api, WebSocket 은 realtime), `data-migration`(persistence 경로), `logging`(로거 클래스 패키지 유지)은
  구조 전환 이슈(APP-945·955·960·965·968·992·993·995·1001 등)가 이미 고쳤습니다. **중복 수정하지 않았고**, `modules.md` 가 그 문서들을 링크합니다.
- `modules.md` 는 매 세션 로드되므로 판단표 중심 약 80줄입니다. 의존 방향 표와 조립 모듈 규칙은 `architecture` 에 이미 있어 복사하지 않고 가리킵니다.
- 기술 스택은 `gradle/libs.versions.toml`(`springBoot = "4.1.1"`)과 `build-logic` 의 toolchain 25 로 확인했습니다. AGENTS.md 의 「Spring Boot 4.1」은 앞선 이슈가 이미 고쳐 두어 Java 25 와 모듈 구성만 더했습니다.

## 증거

### 1. rule 표 줄 (`rg -n 'modules' AGENTS.md harness/README.md`)

```
harness/README.md:13:| [`modules`](rules/modules.md) | 새 코드를 어느 모듈·폴더에 둘지, 모듈 의존 방향, 의존성 선언 위치, 모듈별 빌드 |
AGENTS.md:14:| [`modules`](.claude/rules/modules.md) | 새 코드를 어느 모듈·폴더에 둘지, 무엇을 import 할 수 있는지, 모듈별 빌드 |
```

### 2. 경로·명령 실재

- `modules.md` 의 폴더(`agentdelegation/presentation/mcp·oauth`, `presentation/api·dto·consumer·scheduler·ws`, `note/presentation/ws`, `shared/application/event`, `shared/infra`, `application/exception`, `domain`, `infra/persistence`, `src/testFixtures`)를
  모듈 루트마다 `find` 로 대조해 전부 있음을 확인했습니다. `db/migration` 은 `persistence/src/main/resources/db/migration/` 에 있고 루트에는 없습니다.
- AGENTS.md 의 경로 표 항목(`settings.gradle.kts`, `build-logic/`, `gradle/libs.versions.toml`, `src/test/resources/boundary/`, `api/src/test/…/support/docs/`, `realtime/src/test/…/support/docs/asyncapi/`,
  `persistence/src/testFixtures/…/support/fixture/`, `realtime/src/testFixtures/…/support/stomp/`)도 같은 방식으로 대조했습니다. `.github/workflows/` 에는 `ci.yml`·`deploy.yml` 만 있어 `cd.yml` 언급을 고쳤습니다.
- 명령: `npx --yes @asyncapi/cli validate asyncapi.yml` → 오류 0(정보 1건). `./gradlew clean openapi3` 는 아래 contract.sh 가 돌립니다.
- 모듈별 빌드(JAVA_HOME=corretto 25, `--no-daemon --console=plain`): [`module-builds.log`](module-builds.log)
  - `./gradlew :core:build` 단독 → `BUILD SUCCESSFUL in 21s`
  - `./gradlew :core:build :persistence:build :infra:build :api:build :realtime:build` → `BUILD SUCCESSFUL in 52s`

### 3. 전체 게이트와 기준선

아래 「전체 빌드와 기준선 결과」에 적습니다.

## 새 코드 위치 점검표 (규칙 문서만으로 답할 수 있는가)

답은 `modules.md` 의 위치 표 한 줄이고, 세부는 오른쪽 문서가 이어받습니다. 질문마다 위 두 문서 외의 코드 열람 없이 답이 나옵니다.

| 질문 | 답 (모듈 · 폴더) | 근거 |
|---|---|---|
| 새 REST 엔드포인트 | `api` · `<도메인>/presentation/api/`(DTO는 `dto/`), 로직은 `core` Service | `modules` 위치 표, `api-contract`(핸들러 모양·계약 DocsTest) |
| 새 WebSocket 메시지 | `realtime` · `<도메인>/presentation/ws/`(`dto/`), 계약은 루트 `asyncapi.yml` | `modules` 위치 표, `api-contract`(WebSocket 계약) |
| 새 이벤트와 리스너 | 타입·payload는 `core` · `shared/application/event/`, 리스너는 `core` · 반응하는 도메인 `application/`(소켓으로 내보내는 반응만 `realtime`), 처리 시점 유지 | `modules` 위치 표, `architecture` 「shared」(`EventListenerTimingBaselineTest`) |
| 새 엔티티 | `persistence` · `<도메인>/infra/persistence/` 의 `<모델>Entity`, 모델은 `core` · `<도메인>/domain/`, 마이그레이션은 `persistence/src/main/resources/db/migration/` | `modules` 위치 표, `architecture` 「도메인 모델과 엔티티를 가른 애그리거트」, `data-migration` |
| 새 포트 구현 | DB면 `persistence`, 외부 호출이면 쓰는 모듈 하나면 그 모듈 · 둘 이상이면 `infra` 모듈, 폴더는 `infra/persistence/` 또는 `infra/<외부명>/`. 포트 자체는 `core` · `<도메인>/application/` | `modules` 위치 표, `architecture` 「application 은 외부 클라이언트…」 |
| 새 스케줄러 | 전사 부착·리스·드레인을 만지면 `realtime`, 그 밖은 `api` · `<도메인>/presentation/scheduler/`, 처리는 `core` Service | `modules` 위치 표, `PackageLayoutTest` |
| 새 큐 소비자 | `api` · `<도메인>/presentation/consumer/` | `modules` 위치 표 |
| 새 테스트 | Spring 컨텍스트 없는 단위는 대상 모듈 `src/test/`, 서버 전체 컨텍스트 통합·API·인수·영속 통합은 루트 `src/test/`, `*DocsTest`는 `api`, WebSocket 계약은 `realtime`, 공유 지원 코드는 가장 아래 모듈 `src/testFixtures/` | `modules` 의 테스트 문단, `testing` |
| 새 의존성 | 쓰는 모듈 `build.gradle.kts` 에 직접. BOM 관리면 버전 없이, 아니면 `gradle/libs.versions.toml` | `modules` 「지킬 것」, `architecture` 「모듈 의존 방향」 |
| 새 `Properties` | application 이 읽으면 `core` · `shared/infra/`, 아니면 쓰는 모듈 `infra/` | `modules` 위치 표, `architecture` 「Properties」 |

## 금지 사항과 지키는 수단

수단은 컴파일 오류 · 규칙 테스트 · 리뷰 항목 셋 중 하나 이상입니다. **리뷰만인 행은 `code-review` skill 의 「모듈 구조」 렌즈(굵게 표시)에 올렸습니다.**

| 금지 사항 | 컴파일 | 규칙 테스트 | 리뷰 |
|---|---|---|---|
| `api` ↔ `realtime` 서로 import | 오류(각 `build.gradle.kts` 가 서로를 안 가짐, 절차 `docs/issues/APP-1003-api-sse-remaining-assembly-cleanup/compile-block.sh`) | — | — |
| 하위 모듈끼리 의존(`persistence`·`infra`·`api`·`realtime`) | 오류 | — | — |
| `core` 가 구현 모듈을 의존 | 오류(`core/build.gradle.kts` 에 `project(...)` 없음) | — | — |
| 조립 main 이 `api`·`realtime` import | 오류(`runtimeOnly`) | — | — |
| `core` 에 JPA·엔티티 | 오류(JPA 의존 없음) | `CoreEntityOpenTest`(`core 에는 엔티티와 MappedSuperclass 가 없다`) | — |
| `persistence` 밖에 새 엔티티 | — | `BoundaryRuleTest`(`새 엔티티 선언`) | — |
| 다른 모듈이 `internal` 선언 사용 | 오류 | — | — |
| `domain`·`application` 이 `presentation` import | — | `ModuleBoundaryRuleTest`(`계층 역방향 import`) | — |
| `presentation` 의 새 `infra` import | — | `ModuleBoundaryRuleTest`(`presentation 의 infra import`) | — |
| `core` 의 `domain`·`application` 이 `infra` import (Properties 를 도메인 `infra` 에 둔 경우 포함) | — | `ModuleBoundaryRuleTest`(`공용 계층의 infra import`) | — |
| `realtime` 이 분석·프로젝트·인증 등 금지 도메인이나 api 소속 import | — | `ModuleBoundaryRuleTest`(`realtime 금지 의존`) | — |
| 도메인 사이 후방 import · 순환 · 층 순서에 없는 새 도메인 | — | `BoundaryRuleTest`(`도메인 후방 import`·`도메인 순환`·`층 순서에 없는 도메인`) | — |
| `common` 에 새 공용 타입, `application` 의 `common.infra` import | — | `CommonOwnershipRuleTest`(`common 소속 분류`·`application 의 common.infra import`) | — |
| `@RestController`·`@MessageMapping`·`@Scheduled`·`@SqsListener` 를 알맞은 `presentation` 하위 폴더 밖에 | — | `PackageLayoutTest` | — |
| `Service → Service` 주입 | — | `PackageLayoutTest` | — |
| 규칙 테스트가 `src/main/kotlin` 을 직접 적어 모듈을 빠뜨림 | — | `RepoLayoutTest` | — |
| 이벤트 리스너 처리 시점·순서 변경 | — | `EventListenerTimingBaselineTest`·`ShutdownListenerOrderTest` | — |
| 위치 표와 다른 모듈·폴더 선택(REST·ws·스케줄러·포트 구현 …) | 부분(모듈 의존 위반이면 오류) | `PackageLayoutTest` 는 애너테이션-폴더만 | **모듈 구조 렌즈** |
| 패키지 이름에 모듈 이름을 넣음 | — | — | **모듈 구조 렌즈** |
| 로거를 선언한 클래스의 패키지 이동 | — | — | **모듈 구조 렌즈**(`logging` 렌즈와 함께) |
| 쓰는 모듈 대신 전이 의존에 기대는 의존성 선언 | 오류(그 모듈 단독 `:<모듈>:build` 가 실패) | — | **모듈 구조 렌즈** |
| 버전을 카탈로그·BOM 밖에 적음, 규약 플러그인 대신 설정 복사 | — | — | **모듈 구조 렌즈** |
| 새 모듈의 루트 `dependencies`·`kover` 줄 누락 | — | — | **모듈 구조 렌즈** |
| 옛 마이그레이션 경로(`src/main/resources/db/migration/`)에 파일 | — | — | **모듈 구조 렌즈**(CI 「Check migration versions」는 같은 버전 중복만 봅니다) |
| realtime 모듈만 올린 Spring 컨텍스트 시험 | — | — | **모듈 구조 렌즈** |

## 충돌 가능 파일

형제 이슈가 병렬로 `harness/rules/architecture.md`(모듈 의존 방향 문단 — 이 이슈는 `realtime-owned.txt` 한 구절만 지웠습니다)와
`AGENTS.md` 의 경로 표를 고칠 수 있습니다. AGENTS.md 의 경로 표는 이번에 구조 중심으로 다시 써 줄 단위 충돌이 나기 쉬우니, 충돌하면 이 이슈의 표를 정답으로 두고
상대 이슈의 새 사실만 더하세요. `harness/skills/code-review/SKILL.md` 의 렌즈 표 한 행 추가도 같은 표를 건드리는 다른 이슈와 겹칠 수 있습니다.

## 설계와 달라진 것

없습니다. 초안의 「하는 것」 네 가지를 그대로 했고, 「안 하는 것」(이미 고쳐진 문장 중복 수정·강제 도구 도입·설계 근거 복사)을 지켰습니다.
`logging`·`api-contract`·`data-migration`·`testing` 은 점검 결과 최종 구조와 맞아 손대지 않았습니다.

## 남은 위험

- 위치 표의 `@Scheduled` 판정(전사 부착·리스·드레인이면 `realtime`)은 사람이 읽고 정합니다. 규칙 테스트는 애너테이션과 폴더만 봅니다.
- `architecture.md` 의 「모듈 의존 방향」 문단이 이슈 번호 이력으로 길어져 있습니다. 구조 설명은 `modules.md` 가 맡았으니 다음 정리 이슈에서 그 문단을 줄이면 컨텍스트 비용이 내려갑니다(이 이슈 범위 밖).
- 기준선 비교는 `TranscriptionDrainSchedulerTest`·`AudioIngestHandlerTest` 가 부하 중 간헐 실패할 수 있습니다.

## 전체 빌드와 기준선 결과

- `./gradlew spotlessCheck build`(JDK 25, `--no-daemon --console=plain`) → `BUILD SUCCESSFUL in 2m 38s`, 테스트 3072건 전부 통과, 실패 0. 이 이슈는 코드를 바꾸지 않아 간헐 실패 재실행은 필요 없었습니다.
- 테스트 목록 대조(`test-results.sh compare`, 전체 build 직후, 기준 scratchpad `base-tests.txt` 3024건): 현재 3072건. 기준에만 있는 5건·현재에만 있는 53건은 전부
  APP-948·949·959·978·983·985·991·997·999 등 **이 브랜치에 이미 병합된 영속 분리 이슈**가 추가·개명한 테스트(`…RepositoryIT`, `CoreEntityOpenTest`, `ModuleBoundaryRuleTest` 이름 등)입니다. 이 이슈의 변경은 문서뿐이라 테스트 증감 0건이고,
  기준 대비 건수 3072 는 브랜치 기준 커밋(`26cda8b3a`)의 전체 건수와 같습니다.
- 계약 해시(`contract.sh build` → `compare base-contract.sha256`): `계약 산출물: 차이 없음`, rc 0 (`openapi3.yml` 2f7b0792…, `asyncapi.yml` 56b8892c…).
- 리스너 목록(`listeners.sh gen` ↔ `base-listeners.txt`): 차이 없음.
- 컨텍스트 인벤토리(`inventory.sh compare`): 빠진 빈 0, 늘어난 빈 19(`*Store` 영속 분리 구현 등 위 이슈들이 추가한 것). 이 이슈가 만든 변화는 없습니다.
- 커밋 산출물 점검: `git -c core.quotepath=off show --name-only --format= HEAD | grep -E '(^|/)build/|\.gradle/' | wc -l` → 0.
