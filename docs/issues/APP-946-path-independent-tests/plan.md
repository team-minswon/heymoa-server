# 소스·설정 파일을 읽는 테스트의 경로 독립 — 구현 기록

- 이슈: APP-946 (PRO-57-I02). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I02-path-independent-tests.md`, 시나리오는 같은 폴더 위 `docs/qa.md` (Q12·Q16)
- 모듈 분할도 테스트 내용 변경도 하지 않았다. 파일을 읽는 **경로를 얻는 방식**만 바꿨다. plan 없이 갈 만큼 작아 순서 문서는 이 기록이 전부다

## 변경

`src/test/kotlin/com/heymoa/support/RepoLayout.kt` 한 곳이 저장소 루트와 소스 루트를 준다.

| 기능 | 동작 |
|---|---|
| `RepoLayout.current` | 작업 디렉터리에서 위로 올라가 `settings.gradle.kts` 가 있는 디렉터리를 저장소 루트로 쓴다. 모듈 작업 디렉터리에서 돌아도 같다 |
| `file(상대경로)` | 저장소 루트 기준 파일. 모듈 밖(`asyncapi.yml`, `deploy/ecs/taskdef.json`)도 같은 방식. 없으면 실패 |
| `sourceRoots(sourceSet)` | 루트의 `src/<set>/kotlin` 과 하위 모듈의 `<모듈>/src/<set>/kotlin` 전부(깊이 4, `.`로 시작하는 폴더·`build` 제외 — `.worktrees` 가 섞이지 않는다) |
| `kotlinSources(sourceSet)` | 위 루트 아래 `.kt` 전부. **비면 실패** |

고친 사용처: `BaseExceptionMappingTest`, `PackageLayoutTest`, `ApplicationYamlTest`(소스 2곳을 `kotlinSources`, `application.yml`·`taskdef.json` 을 `file`), `AsyncApiMessageCoverageTest`(`asyncapi.yml`, 테스트 리소스, `kotlinSources("test")`), `AsyncApiContract.load` 기본값. `AsyncApiContractTest`·두 `WebSocketDocsTest` 는 `load()` 를 거쳐 따라온다.

안 바꾼 것: 임시 디렉터리용 `Path.of`(`FlacEncoderIT` 등), 산출물을 쓰는 `ContextInventoryIT`(`user.dir/build`, 읽기가 아니다), `OpenApi3Normalizer.main` 의 인자 경로(Gradle 이 넘긴다).

새 시험 `RepoLayoutTest` 7건: 루트 하나·모듈 여럿(`build`·`.worktrees` 제외)·소스 집합 구분·소스 0개 실패·없는 파일 실패·루트 탐색, 그리고 helper 가 돌려준 main 소스 수 = `git ls-files --cached --others --exclude-standard -- ':(glob)**/src/main/kotlin/**/*.kt'` 로 센 수(Q16).

## 완료 기준 증거 (2026-10-07)

| 기준 | 결과 |
|---|---|
| 상대 경로 리터럴이 없다 | `rg 'File\("\|Path\.of\("\|Paths\.get\("' src/test/kotlin` 결과가 임시 파일 용도(`merged.flac`)와 `RepoLayout` KDoc·`Path.of("")`(작업 디렉터리 시작점)뿐 |
| helper 단위 시험 | 위 `RepoLayoutTest` 통과 |
| 작업 디렉터리를 바꿔도 통과 | 커밋하지 않는 init script(`allprojects { tasks.withType(Test).configureEach { doFirst { workingDir = file("src/test/kotlin") } } }`, `-I`)로 `test` 의 작업 디렉터리를 `src/test/kotlin` 으로 바꿔 `RepoLayoutTest`·`BaseExceptionMappingTest`·`PackageLayoutTest`·`ApplicationYamlTest`·`AsyncApi*`·`*WebSocketDocsTest` 실행 → BUILD SUCCESSFUL. **변경 전 코드로 같은 설정을 돌리면 `BaseExceptionMappingTest` 와 `ApplicationYamlTest`(taskdef) 가 실패**해 설정이 실제로 적용됨을 확인했다. `build.gradle.kts` 는 건드리지 않았다. (`tasks.test { workingDir = … }` 직접 설정은 어딘가에서 덮여 효과가 없었고 `doFirst` 로 바꿔야 적용됐다) |
| 소스 수 단언 | `돌려준 main 소스 수가 git 이 추적하는 소스 수와 같다` 통과 |
| 기준선 대조 | 아래 |

## 기준선 대조 (기준 커밋 `c0c98a8a` = APP-944 기준)

`./gradlew spotlessCheck build` BUILD SUCCESSFUL(3분 39초, 2931건 전부 통과·실패 0·skip 0).

- `test-results.sh compare`: 기준 대비 **새 시험 `RepoLayoutTest` 7줄만 늘었고 다른 차이 없음**(종료 코드 1은 추가된 줄 때문이다. 기준 `baseline/test-results.txt` 는 APP-944 의 것이라 이 이슈에서 바꾸지 않는다). 불안정 `TranscriptionDrainSchedulerTest` 는 이번 전체 실행에서 실패하지 않았다
- `listeners.sh compare`: 차이 없음, 0
- `inventory`: 전체 build 가 쓴 `build/baseline/inventory.txt` 가 `baseline/inventory.txt` 와 `cmp` 동일
- `contract.sh build` 후 `compare baseline/contract.sha256`: 차이 없음, 0
