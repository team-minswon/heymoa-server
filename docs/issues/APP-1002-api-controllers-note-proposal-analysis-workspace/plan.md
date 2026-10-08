# api 이전 1 — note · proposal · analysis · workspace 컨트롤러 (I32) — 구현 기록

- 이슈: APP-1002 (PRO-57-I32). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I32-api-move-1.md`
- 이동은 `git mv` 이고 파일 내용은 한 글자도 바뀌지 않았다(패키지 불변). 바뀐 것은 규칙 문서 2개(`harness/rules/architecture.md`·`AGENTS.md` 한 문장씩)뿐이다. `api/build.gradle.kts` 는 컴파일러가 더 요구한 의존이 없어 그대로다

## 이동 목록 (93개, 250 미만이라 한 커밋 → `api/src/main/kotlin/` 같은 경로)

| 도메인 | `presentation/api` 파일 수 |
|---|---|
| note | 18 (컨트롤러 4, dto 14) |
| proposal | 하위 `api` 전부 (컨트롤러 5, dto) |
| analysis | 컨트롤러 5, dto (`MeetingAnalysisCallbackReader` 포함) |
| workspace | 컨트롤러 4, dto |

남긴 것: 없음. 스케줄러(`presentation/scheduler`)는 APP-998(#400)이 같은 api 로 옮겼고 rebase 로 합쳤다.
테스트는 이 이슈에서 옮기지 않았다(조립 test 에 남음).

## 닫힘 확인

이동 묶음 93개의 `import com.heymoa.*` 237개(고유)를 분류했다: `core` 172, 이동 묶음 안(같은 도메인 `presentation.api.dto`) 56, 이미 api 에 있는 것(APP-982 의 봉투·보안·검증) 5, 나머지 4건은 `shared` 의 최상위 확장 함수(`reject`·`heymoaAiReader` 등, core). **조립 모듈에 남은 파일을 가리키는 import 가 0건**이라 포트 우회·공용 계층 이동이 필요 없었다. 반대로 core·persistence·infra·realtime 에서 이동 묶음을 import 하는 곳도 0건이다. `:api:compileKotlin` 이 core 만으로 통과했다.

## 허용 목록

삭제 0줄·추가 0줄. `presentation-infra-imports.txt` 의 `같은-모듈-내(api)` 줄 중 이 묶음 파일은 없다(proposal 스케줄러 줄은 APP-998 이 처리).

## 증거

기준 = 이동 전 HEAD(`375cb2c6`)를 별도 워크트리에서 같은 방식으로 빌드한 값.

| 기준 | 결과 |
|---|---|
| `./gradlew spotlessCheck build` | 이동 후 `BUILD SUCCESSFUL in 3m 17s`, 3024건 실패 0 (이동 전 4m 30s, 같은 3024건) |
| `:api:compileKotlin` / `:api:build` | `core` 만으로 통과 (`api` 의 `project :` 의존은 core 하나) |
| 테스트 목록 (`test-results.sh gen` 전·후 diff) | **차이 없음 — 감소·개명 0건** (DocsTest·ApiTest·인수 포함) |
| 계약 (`contract.sh build` 전·후 → `compare`) | `계약 산출물: 차이 없음` — openapi3 `2f7b0792…a7f276`, asyncapi `56b8892c…b0a53` |
| 리스너 (`listeners.sh gen` 전·후 diff) | 같다(66줄) |
| 인벤토리 (`inventory.sh gen` 전·후 diff) | 같다(1473줄) |
| 규칙 테스트 | `ModuleBoundaryRuleTest`·`CommonOwnershipRuleTest`·`BoundaryRuleTest`·`PackageLayoutTest`·`RealtimeOwnershipRuleTest` 전체 build 안에서 통과. 허용 목록 변경 없음 |
| kover | `koverXmlReport` 에 `workspace/presentation/api/WorkspaceController` 포함 |
| 실행 jar | `BOOT-INF/lib/api.jar`(745KB)에 4개 도메인 컨트롤러 6개 클래스 확인 |
| `docker build -f deploy/app/Dockerfile .` | 통과 |
| 단일 jar 기동 | 별도 기동은 하지 않았다. 전체 build 의 `@SpringBootTest`(ContextInventoryIT·인수 테스트)가 같은 클래스패스로 전체 컨텍스트를 올려 통과했다 |

## 남은 위험·충돌 가능 파일

- `harness/rules/architecture.md` 모듈 절 한 문단과 `AGENTS.md` 경로 표 한 줄 — APP-987·APP-998 이 같은 줄을 고친다. rebase 때 양쪽 문구를 합친다
- `architecture.md` 충돌은 APP-998 문장을 그대로 두고 APP-1002 문장을 APP-982 문장 뒤에 다시 붙여 풀었다. `api/build.gradle.kts` 는 이 이슈가 건드리지 않았다
- DocsTest 슬라이스(`AbstractWebTest`)는 조립 test 에 남아 있고 컨트롤러가 같은 패키지·같은 클래스패스라 `@MockkBean(types)` 목록은 변경 없다
