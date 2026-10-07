# api 이전 — MCP · OAuth 인가 서버 · 에이전트 위임 컨트롤러 (I53) — 구현 기록

- 이슈: APP-987 (PRO-57-I53). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I53-api-move-mcp-oauth.md`
- 이동은 `git mv` 이고 파일 내용은 바뀌지 않았다(패키지 불변). 기준 = 같은 커밋(`375cb2c6`)을 별도 워크트리에서 빌드한 값

## 이동 목록 (27개 → `api/src/main/kotlin/` 같은 경로)

`agentdelegation/presentation/` 의 `api`(컨트롤러 2 + dto 4), `mcp`(9: 보안 체인 `McpSecurityConfig` @Order 2·`AgentTokenAuthenticationFilter`·`McpServerConfig`·도구), `oauth`(11: 보안 체인 `AgentOAuthSecurityConfig` @Order 3·필터·토큰 엔드포인트 핸들러·직렬화 provider). 스케줄러(`presentation/scheduler`)는 APP-998 이 옮겼다. 테스트는 조립 모듈에 그대로(후속).

## 닫힘 확인

옮긴 묶음이 import 하는 것은 `core`(application·domain·shared)와 이미 `api` 에 있는 것(`infra/oauth/*`, `common/presentation/api/*`)뿐이다. 조립 모듈 클래스를 가리키는 import 가 없어 포트 우회·공용 계층 이동이 필요 없었다.

## 빌드 설정

`api/build.gradle.kts` 에 `libs.mcp`(MCP Java SDK) 하나를 더했다 — 컴파일러가 요구한 유일한 것이고 루트가 이미 같은 버전으로 선언한다. 루트는 그대로(조립에 `mcp` 의존이 남지만 제거는 후속).

## 체인 순서·자동 구성 제외 (설계와 달라진 것 없음 ③)

임시 시험(`FilterChainProxy.filterChains` 의 빈 이름·매처·필터 클래스 목록, 커밋하지 않음)을 이동 전·후 돌려 **출력이 같다**: 0 actuator → 1 `/internal/**` → 2 `/mcp`(McpSecurityConfig) → 3 에이전트 OAuth(AgentOAuthSecurityConfig) → 4 any(`SecurityConfig`). 자동 구성 제외(`OAuth2AuthorizationServer*AutoConfiguration`)는 루트 `application.yml` 이 정하고 단일 부트 조립이라 모듈이 달라도 적용된다(단일 jar 기동으로 확인).

## 증거

| 기준 | 결과 |
|---|---|
| `clean spotlessCheck build` (`kspCaches` 삭제 뒤) | 통과, 3024건 실패 0. `ApplicationYamlTest` 포함 |
| `:api:build` | 통과(`core` 만으로) |
| 테스트 목록 (`test-results.sh gen` 이동 전·후 diff) | **차이 없음 — 감소·개명 0건**. mcp·oauth·api 12개 클래스 전부 PASSED |
| 계약 (`contract.sh build` 전·후 compare) | 차이 없음 — openapi3 `2f7b0792…a7f276`, asyncapi `56b8892c…b0a53` |
| 리스너 (`listeners.sh gen`, SRC=저장소 전체) | 같다(83줄) |
| 인벤토리 (`inventory.sh gen` 전·후 diff) | 같다(1473줄) |
| kover | `koverXmlReport` 에 `presentation/{api,mcp,oauth}` 클래스 25개 |
| 실행 jar | `BOOT-INF/lib/api.jar` 포함 |
| `docker build -f deploy/app/Dockerfile .` | 통과 |
| 단일 jar 기동 | 임시 PostgreSQL 18·Valkey, `local` 프로필(agent-oauth 켜짐), SQS 리스너 끔 — `/actuator/health` `UP`, 로그 ERROR/Exception 0줄. 무인증 `/v1/users/me`·`/internal/x`·`/mcp` 401, 인가 서버·보호 리소스 메타데이터 200 |

APP-944 `baseline/*.txt` 는 `c0c98a8a` 기준이라 이후 dev 변화로 이미 다르다(테스트 추가·개명, 리스너 변경). 그래서 이 이슈는 직전 커밋 대 이동 후로 맞댔다.

## 문서·허용 목록

`harness/rules/architecture.md` 모듈 절과 `AGENTS.md` 경로 표에 소속을 적었다. 허용 목록 변경 없음(`presentation-infra-imports.txt` 의 `같은-모듈-내(api)` 6줄은 원본·대상이 이제 둘 다 api 라 그대로 유효).

## 남은 위험·충돌 가능 파일

- `harness/rules/architecture.md` 모듈 절 한 문단, `AGENTS.md` 경로 표 한 줄, `api/build.gradle.kts` 의존 목록 — APP-1002·APP-998 이 같은 자리를 고친다
- lab 에서 인가 코드 → 토큰 발급 흐름 이동 전후 확인은 병합 뒤 사람 몫(이슈 본문)
