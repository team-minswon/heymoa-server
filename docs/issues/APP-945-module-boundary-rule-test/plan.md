# 모듈 경계 규칙 테스트 — 구현 기록

- 이슈: APP-945 (PRO-57-I23). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I23-module-boundary-rule-tests.md`
- 기준 커밋: `998e2d3a`(APP-947). main 소스는 한 줄도 안 바꿨다 — 테스트·테스트 리소스·규칙 문서뿐이다. 허용 목록 항목 해소·모듈 이동은 하지 않았다

## 변경

| 파일 | 무엇 |
|---|---|
| `src/test/kotlin/com/heymoa/support/RepoLayout.kt` | 소스 위치를 폴더 탐색이 아니라 `settings.gradle.kts` 의 `include(...)` 선언(주석·`includeBuild` 제외)에서 얻은 모듈 목록(`modules`, 조립 모듈 `root` 가 앞)으로 바꿨다. `moduleSources()` 가 소스와 소속 모듈을 돌려준다. 소스가 아직 없는 모듈은 건너뛰고 전부 비면 실패. `without(module)` 은 모듈이 빠진 배치(시험용) |
| `RepoLayoutTest.kt` | 새 모듈 목록 규칙 시험, 소스 수 == 모듈별 `git ls-files` 합 단언, 모듈을 빼면 그 단언이 실패하는 시험(임시 git 저장소) |
| `ModuleBoundaryRuleTest.kt`(새) | 같은 모듈 안 계층 규칙 셋(아래) |
| `BoundaryRuleTest.kt` | 소스를 `moduleSources()` 로 읽고, 새 엔티티 선언 규칙을 「영속 모듈 밖」 기준으로 바꿨다 |
| `resources/boundary/presentation-infra-imports.txt`(새) | 현재 presentation → infra import 40줄 + 끊는 이슈 |
| `resources/boundary/core-infra-imports.txt`(새) | `AuditableEntity` 한 줄(APP-950) |
| `harness/rules/architecture.md` | `ModuleBoundaryRuleTest`·`RepoLayout` 경유 규칙·엔티티 규칙 기준 변경 |

규칙 테스트 중 소스를 읽는 것은 이미 전부 `RepoLayout.current` 를 거친다(`PackageLayoutTest`·`BoundaryRuleTest`·`RealtimeOwnershipRuleTest`·`EventListenerTimingBaselineTest`·`ApplicationYamlTest`·`BaseExceptionMappingTest`). `src/main/kotlin` 을 직접 적는 테스트는 `RepoLayoutTest` 의 시험 입력뿐이다. `@Scheduled` 풀 이름 ↔ 빈(`ApplicationYamlTest`)은 `kotlinSources()` 가 모든 모듈을 한꺼번에 돌려주므로 한 모듈에 갇히지 않는다.

## 규칙 판단

| 규칙 | 범위 | 허용 목록 |
|---|---|---|
| `계층 역방향 import` — domain·application → presentation | 모든 모듈 | 없음(현재 위반 0) |
| `presentation 의 infra import` | 모든 모듈 | 40줄, 항목마다 끊는 이슈. 줄 단위로 낡은 항목은 실패 |
| `공용 계층의 infra import` — domain·application → infra | **`core` 모듈만** | `AuditableEntity` 하나(APP-950). **낡은 줄을 실패로 세지 않는다** |
| `새 엔티티 선언` | 영속 모듈(`persistence`) 밖 전부 | 기존 `entity-declarations.txt` 그대로 |

판단 두 가지(오독하기 쉬운 것).
1. **공용 계층 규칙은 루트(조립 모듈) 소스를 안 본다.** 이동 전이라 `application` 이 같은 도메인의 `infra` 를 부르는 파일이 약 150줄 있고, 그것은 파일이 api·realtime·persistence 로 갈릴 때 컴파일이 막는 종류다. 루트에 이 규칙을 걸면 허용 목록이 이동 이슈마다 수백 줄 갱신된다. 규칙이 필요한 곳은 `core` 에 소스가 들어오는 순간부터다. 엔티티 규칙은 반대로 영속 모듈만 빼고 전부 막는다 — 루트도 「영속 모듈 밖」이라 현재 목록이 그대로 상한이다.
2. **`core-infra-imports.txt` 는 낡은 줄 검사가 없다.** 지금 core 가 비어 있어 줄이 0건을 가리키는 것이 정상이고, 감사 기반 클래스를 쓰는 엔티티가 core 로 오는 시점은 이동 이슈마다 달라 「이 줄이 소스에 있어야 한다」를 강제하면 이동 순서를 묶는다. 지우는 시점은 APP-950 이다. (허용 목록 「줄이기만」 원칙의 이슈가 요구한 예외다)

끊는 이슈 번호: presentation 항목은 I19(presentation → infra 정리), `common/presentation` 은 I20(common 해체 2) 로 적었다 — docs 초안 번호이고 **APP 번호는 확인하지 못했다**. 이슈를 발행한 쪽이 APP 번호로 바꿀 자리다. 어느 항목이 정말 어느 이슈가 끊는지는 I19 의 분류(같은 모듈 어댑터로 표시하는 것 vs 포트로 끊는 것)가 정하며 이 이슈는 근거 없이 나누지 않았다.

## 음성 시험 (임시 변경 → 확인 → 되돌림)

임시 파일: `core/src/main/kotlin/com/heymoa/zz/{infra/Zi.kt, domain/Z.kt(@Entity + infra import)}`, `persistence/src/main/kotlin/com/heymoa/zy/domain/Y.kt(@Entity)`, `api/src/main/kotlin/com/heymoa/zx/{presentation/P.kt(infra import), infra/Xi.kt, application/A.kt(presentation import)}`. `./gradlew test --tests '*ModuleBoundaryRuleTest' --tests '*BoundaryRuleTest'` 가 5건 실패했고 메시지는 다음과 같았다.

| 기대 | 실제 출력 |
|---|---|
| 규칙 위반 import 가 어느 모듈에서든 파일·규칙 이름과 함께 실패 | `[계층 역방향 import] com/heymoa/zx/application/A.kt (모듈 api): com.heymoa.zx.presentation.P`, `[presentation 의 infra import] com/heymoa/zx/presentation/P.kt (모듈 api): …Xi`, `[공용 계층의 infra import] com/heymoa/zz/domain/Z.kt (모듈 core): …Zi` |
| core 의 허용 밖 엔티티는 실패, persistence 의 같은 선언은 통과 | `[새 엔티티 선언] … 영속 모듈에 두세요: [com/heymoa/zz/domain/Z.kt]` — `zy/domain/Y.kt` 는 목록에 없음 |
| 부수 확인 | `층 순서에 없는 도메인 [zz, zy, zx]` 도 실패(새 도메인 폴더 규칙, 예상대로) |
| 소스 0개 실패 | 단위 시험 `RepoLayoutTest.소스가 없으면 실패한다`(모듈 폴더가 비어 있어도 실패). 저장소 전체를 비우는 시험은 main 컴파일이 먼저 깨져 실제로는 못 돌렸다 — **단위 시험으로만 확인** |
| 모듈 하나를 빼면 소스 수 단언 실패 | `RepoLayoutTest.모듈 목록에서 소스를 가진 모듈을 하나 빼면 …`(임시 git 저장소의 `api` 를 뺌 → `AssertionError`). 소스를 지워도 `git ls-files --cached` 는 추적 파일을 세므로 합이 어긋난다 |

되돌린 뒤 `git status` 에는 이 이슈의 파일만 남았고 `core`·`persistence`·`api` 에는 `build.gradle.kts` 뿐이다.

## 검증

- `./gradlew spotlessCheck build` 전체 통과(5분 35초)
- 테스트 목록(`test-results.sh compare`): 사라진 테스트·상태 변화 0. 늘어난 64건은 이 이슈의 `ModuleBoundaryRuleTest` 7건·`RepoLayoutTest` 이름 변경과 기준선 이후 병합된 이슈들의 것
- 계약·리스너·인벤토리: main 소스·계약·설정을 안 바꿔 `HEAD` 와 같다(`git diff HEAD -- src/main` 빈 결과). `listeners.sh compare` 가 「차이 있음」인 것은 기준선(`c0c98a8a`)과 프로젝트 브랜치의 기존 차이이고 이 이슈와 무관하다

## 남은 위험·충돌 가능 파일

- `harness/rules/architecture.md`·`boundary/*.txt`·`BoundaryRuleTest.kt`·`RepoLayout.kt` 는 형제 이슈(I19·I24~ 이동)가 같이 건드린다. 특히 이동 이슈는 `presentation-infra-imports.txt` 의 줄을 지우고, `entity-declarations.txt` 의 줄을 지운다
- 소스 수 단언은 `git` 이 있어야 돈다(기존 테스트와 같다)
- presentation 규칙은 **같은 모듈에 남는 어댑터** 와 모듈을 넘는 의존을 구분하지 않는다 — I19 가 줄을 지우거나 같은 줄에 표시 근거를 적는다

## rebase 때 바로잡은 것

이 이슈의 첫 빌드는 APP-974(Properties·실행기 이름을 `shared/infra` 로 이동)가 먼저 병합되면서 `presentation 의 infra import` 규칙이 실패했다. 옛 Properties 5줄은 낡은 항목이라 허용 목록에서 지웠고, 같은 5곳이 새로 import 하는 `com.heymoa.shared.infra.*` 는 규칙이 세지 않게 했다 — `shared` 는 모든 도메인이 쓰는 공용 계층이라 그 설정 타입을 presentation 이 읽는 것은 막을 대상이 아니다. 규칙 자체 시험에 이 경우를 더했다.
