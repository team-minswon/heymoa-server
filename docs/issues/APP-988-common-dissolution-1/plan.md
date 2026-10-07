# common 해체 1 — 순수 타입 이동 — 구현 기록

- 이슈: APP-988 (PRO-57-I10). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I10-common-dissolution-types.md`
- 변경은 파일 이동(`git mv`)과 `package`·`import` 줄, KDoc 속 전체 이름, 경계 규칙 테스트 층 순서 한 줄, 규칙 문서 한 절뿐이다. 로직·시그니처·직렬화 형태는 그대로다

## 옮긴 타입 (5파일, 도착은 APP-981 이 정한 `com.heymoa.shared`)

| 타입 | 출발 | 도착 |
|---|---|---|
| `BaseException` · `RetryLater` · `singleLine`(TextNormalization.kt) | `common.domain` | `shared.domain` |
| `reject`(Invariants.kt) | `common.application` | `shared.application` |
| `AiResultInvalidException` | `common.application.exception` | `shared.application.exception` |

`common.domain` 에 파일이 남지 않는다. `common.application` 에는 `LoadBalancerDrainingEvent`(드레인 신호, I16 몫)만 남는다.

## 옮기지 않은 것

- `AuditableEntity`·`JpaConfig`·`QuerydslConfig`·`AfterCommit`·`DbConstraint`(`common.infra.persistence`): 엔티티 분리 전까지 그대로(이슈의 안 하는 것)
- `LoadBalancerDrainingEvent`: I16
- 응답 봉투·전역 예외 핸들러·보안·설정: 다음 초안

## 판단

- **`BoundaryRuleTest.LAYER_ORDER` 를 `common`·`shared` → `shared`·`common` 으로 뒤집었다.** APP-981 은 `shared` 의 예외가 `common.domain.BaseException` 을 상속해 `shared` 를 `common` 위에 두었다. 이제 `BaseException` 이 `shared` 로 왔으므로 `shared` 는 `common` 을 import 하지 않는다. 반대로 `common`(`infra/ai/AiResultReading` 등 non-presentation)이 `shared` 를 import 하는데 옛 순서로는 후방으로 세어진다(시도해 테스트가 잡았다). 새 허용 줄을 더하는 대신 층을 바로잡았다. `harness/rules/architecture.md` 의 `shared` 절(구조 그림·「맨 아래」 문장)도 같이 고쳤다
- `TextNormalization.kt` KDoc 에 `[com.heymoa.workspace.domain.Workspace.createDefault]` 링크가 있다. import 가 아니라 주석이고, 이동 diff 를 package·import 줄만으로 유지하려고 건드리지 않았다. `rg 'import com.heymoa.(?!shared|common)'` 로 옮긴 5파일에 도메인 import 가 없음을 확인했다
- `V22__fold_control_chars_in_names.sql` 의 주석에 `com.heymoa.common.domain.singleLine` 이 있다. Flyway 체크섬 때문에 **고치지 않았다**(일괄 치환이 바꾼 것을 되돌렸다)

## 문자열 참조 점검

`rg '"[^"]*com\.heymoa\.common\.(domain|application)' src` 0건(JPQL·`select new`·`@Convert`·직렬화 타입 이름에 옮긴 타입 없음). 옮긴 5파일에 로거 선언 없음. `rg 'com\.heymoa\.common\.(domain|application)' src` 는 `LoadBalancerDrainingEvent` import 3곳과 그 파일의 package 뿐이다.

## 허용 목록 변화

`backward-imports.txt`·`entity-declarations.txt` 줄 변화 없음(diff 0). 새 줄을 더하지 않았다. `LAYER_ORDER` 만 위 판단대로 바꿨다.

## 충돌 위험

- import 줄 변경이 main·test 합 120여 파일에 퍼진다(`BaseException` 이 많다). 형제 이슈 APP-984·994 가 같은 파일의 import 블록을 건드리면 import 줄 충돌이 난다 — `com.heymoa.common.domain.*` / `common.application.reject` 를 `com.heymoa.shared.…` 로 바꾸면 해결되는 기계적 충돌이다. ktlint 가 import 를 사전순으로 요구하므로 `spotlessApply` 가 필요하다
- 병행 브랜치가 옛 패키지를 import 하는 새 파일을 더하면 컴파일이 깨진다

## 완료 기준 증거 (2026-10-07)

| 기준 | 증거 |
|---|---|
| `common/domain` 파일 없음, `common/application` 은 신호 타입만 | `find src/main/kotlin/com/heymoa/common/{domain,application}` → `application/LoadBalancerDrainingEvent.kt` 하나 |
| 옮긴 타입이 도메인을 import 안 함 | 위 `rg` 0건 |
| package·import 줄 외 변경 없음 | `git diff -M` 의 변경 줄 중 package·import 가 아닌 것은 KDoc 링크 3줄뿐(전체 이름을 가리키는 주석) |
| 예외 매핑 소스 스캔 | `BaseExceptionMappingTest` 통과 |
| 기준선 대조 | 아래 |

## 기준선 대조

`./gradlew spotlessCheck build` BUILD SUCCESSFUL.

- `test-results.sh compare`: 줄어든 것·이름이 바뀐 것 없음(`<` 0줄). 늘어난 줄은 `BoundaryRuleTest` 10·`RepoLayoutTest` 7·`EventListenerTimingBaselineTest` 8과 프로젝트 브랜치가 이미 가진 선행 이슈(APP-969 등)의 통합 테스트 6줄 — 이 이슈가 더한 테스트는 없다
- `listeners.sh compare`: 차이 없음
- `inventory`: `build/baseline/inventory.txt` 와 `baseline/inventory.txt` 가 `cmp` 동일
- `contract.sh build` 후 `compare baseline/contract.sha256`: 차이 없음(openapi3 `2f7b0792…`, asyncapi `56b8892c…`)

## 남은 위험

- `shared` 가 이제 예외 기반 타입과 불변식 유틸까지 갖는다. 모듈 분리(I60 이후) 때 `core` 로 갈 대상이라 패키지만 바뀌는 기계적 이동이다
- `LAYER_ORDER` 에서 `common` 이 `shared` 위로 간 것은 `common` 해체(I20) 때 사라질 임시 상태다
