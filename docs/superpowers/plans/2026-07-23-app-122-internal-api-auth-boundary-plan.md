# APP-122 internal API 인증 경계 Implementation Plan

> 설계 근거는 `docs/superpowers/specs/2026-07-23-app-122-internal-api-auth-boundary-design.md`가
> 단일 출처다. 이 문서를 근거로 코드를 되돌리지 말 것.

**Goal:** `/internal/**` 전 경로를 `X-Internal-Token` 필터로 기본 차단하고, 계약을 security scheme으로 표현한다.

**Architecture:** Spring Security 필터 체인 하나를 `/internal/**` 전용으로 추가한다. 검증 로직은
필터가 갖고, 컨트롤러·application의 기존 검증 코드는 삭제한다.

## Global Constraints

- 헤더 이름 `X-Internal-Token`, 설정 키 `internal-api.token` (기존 값 유지)
- 401 본문은 기존 `AppErrorResponse`의 `UNAUTHORIZED` — 형식을 새로 만들지 않는다
- 토큰 비교는 `MessageDigest.isEqual` (상수 시간)
- 빈 토큰 설정은 기동 실패
- 미러(`heymoa-server.openapi.yml`) 손 수정 금지 — 생성물로만 갱신

---

### Task 1: 필터 + 체인

**Files:**
- Create: `src/main/kotlin/com/heymoa/common/presentation/api/security/InternalTokenAuthenticationFilter.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/security/SecurityConfig.kt`
- Test: `src/test/kotlin/com/heymoa/common/presentation/api/security/InternalTokenAuthenticationFilterTest.kt`

- [ ] **Step 1: 실패하는 테스트** — `@WebMvcTest(AnalysisCallbackController::class)` + `AbstractWebTest`.
  헤더 없음 → 401 + `error.code == "UNAUTHORIZED"` + 서비스 미호출 / 틀린 토큰 → 401 / 맞는 토큰(`test-internal-token`) → 204 + 서비스 호출.
- [ ] **Step 2: 실패 확인** — 콜백은 현재 무방비라 헤더 없이도 204가 나온다.
- [ ] **Step 3: 필터 구현** — `OncePerRequestFilter`, 일치 시
  `UsernamePasswordAuthenticationToken("heymoa-ai", null, emptyList())`를 컨텍스트에 넣고 통과.
  불일치·부재는 컨텍스트를 비운 채 통과(체인이 401 렌더).
- [ ] **Step 4: 체인 등록** — `internalSecurityFilterChain` `@Order(1)`,
  `securityMatcher("/internal/**")`, `addFilterBefore(filter, UsernamePasswordAuthenticationFilter)`,
  `authorize(anyRequest, authenticated)`, entryPoint 지정. 기존 체인은 `@Order(2)`로 내리고
  `authorize("/internal/**", permitAll)` 제거.
- [ ] **Step 5: 통과 확인** + 커밋

### Task 2: 기존 검증 경로 삭제

**Files:**
- Delete: `agentcontext/application/InternalApiAccessHandler.kt`, `agentcontext/application/exception/InternalApiUnauthorizedException.kt`
- Modify: `agentcontext/presentation/api/InternalAgentContextController.kt`, `common/presentation/api/GlobalExceptionHandler.kt`
- Modify: `src/test/kotlin/com/heymoa/agentcontext/presentation/api/InternalAgentContextControllerDocsTest.kt`

- [ ] **Step 1** 컨트롤러에서 `@RequestHeader` 파라미터와 `requireInternalCaller` 호출 제거, 클래스 주석을 필터 기준으로 정정
- [ ] **Step 2** handler·예외·GlobalExceptionHandler 분기 삭제
- [ ] **Step 3** DocsTest: `internalApiAccessHandler` MockkBean과 stub 제거, 요청 토큰을 `test-internal-token`으로,
  `requestHeaders(...)` 스니펫 제거, `getInternalWorkspaceNotes_Unauthorized` 테스트 삭제
- [ ] **Step 4** `./gradlew test --tests '*InternalAgentContext*'` 통과 + 커밋

### Task 3: 계약 표현 (normalizer)

**Files:**
- Modify: `src/test/kotlin/com/heymoa/support/docs/OpenApi3Normalizer.kt`
- Modify: `src/test/kotlin/com/heymoa/analysis/presentation/api/AnalysisCallbackControllerDocsTest.kt`

- [ ] **Step 1** `internalOperations` 집합 신설(콜백·노트 컨텍스트·워크스페이스 노트 3종),
  `publicOperations`에서 제거
- [ ] **Step 2** security 적용 분기: internal → `internalToken`, public → 빈 배열, 그 외 → `accessCookie`.
  보호 판정은 `key !in publicOperations`라 internal은 공통 401을 받는다
- [ ] **Step 3** `components.securitySchemes.internalToken` (apiKey / header / `X-Internal-Token`) 추가
- [ ] **Step 4** 콜백 DocsTest 요청에 헤더 추가(없으면 401)
- [ ] **Step 5** `rm -rf build/generated-snippets build/api-spec && ./gradlew spotlessCheck build openapi3`,
  생성 스펙에서 세 operation의 security·401 확인 + 커밋

### Task 4: 계약 문서 + 후속 이슈

**Files:**
- Modify: `docs/contracts/heymoa-ai.openapi.yml` (별도 repo)

- [ ] **Step 1** 콜백도 `X-Internal-Token`을 요구한다고 명시(현재는 조회 2경로만 적혀 있다)
- [ ] **Step 2** docs 커밋·push
- [ ] **Step 3** heymoa-ai 이슈 신설 — High, 이민형, 배포 순서 경고 포함
- [ ] **Step 4** `./gradlew openapi3` 산출물을 `docs/contracts/heymoa-server.openapi.yml` 미러로 복사·push
  (AGENTS.md ③ — 계약이 바뀌면 같은 PR 흐름에 미러 갱신을 포함한다)
