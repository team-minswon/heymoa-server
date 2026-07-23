# APP-122 internal API 인증 경계 설계

`/internal/**` 전 경로에 `X-Internal-Token` 공유 시크릿을 강제한다. 지금은 컨트롤러 메서드가 각자
검증을 호출하는 구조라 **빠뜨리면 조용히 열린다** — 실제로 분석 콜백이 그렇게 열려 있다.

## 현재 상태 (코드 실측)

| 경로 | 검증 | 비고 |
|---|---|---|
| `GET /internal/v1/workspaces/{workspaceId}/notes` | O | 컨트롤러가 `InternalApiAccessHandler.requireInternalCaller` 호출 |
| `GET /internal/v1/notes/{noteId}/context` | O | 같음 |
| `POST /internal/v1/callbacks/analyses/{analysisId}` | **X** | 검증 없음 — 분석 결과 위조 가능 |

`SecurityConfig`는 `/internal/**`을 `permitAll`로 두고, 실제 검증은 APP-121이 컨트롤러 레벨에
심어 둔 것이다. 새 internal 엔드포인트를 추가하는 사람이 `@RequestHeader` + `requireInternalCaller`를
잊으면 인증 없이 열린다. 콜백이 그 증거다.

## 검토에서 자문한 것

**Q. 필터인가 메서드별 검증인가?**
필터다. 메서드별 검증은 **기본값이 열림**이라 이미 한 번 실패했다. 필터는 기본값이 닫힘이라
새 경로가 자동으로 보호된다. 이슈가 요구한 것도 필터다.

**Q. 어떤 필터 메커니즘인가?**
Spring Security 필터 체인을 하나 더 둔다(`securityMatcher("/internal/**")`). 이유:
① 401 본문을 기존 `RestAuthenticationEntryPoint`·`AppResponseWriter`가 렌더해 다른 401과 형식이 같다
② 인가 규칙을 찾는 사람이 보는 자리(`SecurityConfig`)에 규칙이 남는다
③ 서블릿 필터를 따로 등록하면 오류 본문을 손으로 써야 하고, `HandlerInterceptor`는 보안 이후라 늦다.

**Q. 검증 로직을 어디에 두나?**
필터 안에 둔다. 지금은 `agentcontext/application/InternalApiAccessHandler`에 있는데, 이건
application 계층이면서 presentation 필터가 호출하게 되어 AGENTS.md ②의 흐름과 어긋난다.
로직이 상수 시간 비교 몇 줄이라 필터로 옮기고 handler와 전용 예외
(`InternalApiUnauthorizedException`, `GlobalExceptionHandler` 분기)는 **삭제**한다.

**Q. 설정 실수로 열리지 않나?**
`internal-api.token`이 빈 문자열이면 헤더도 빈 값으로 통과한다. 빈 토큰이면 **기동 시 실패**시킨다 —
조용히 열리는 것보다 뜨지 않는 게 낫다.

**Q. 계약에 이 시나리오가 있나?**
부분만 있다. `heymoa-ai.openapi.yml`은 **조회 API 두 경로만** 헤더를 요구한다고 적었고
분석 콜백은 빠져 있다. 콜백에 강제하는 것은 **계약 변경**이므로 계약을 먼저 고치고,
heymoa-ai 반영 이슈를 신설한다.

**Q. 배포 순서 위험은?**
있다. 서버가 먼저 배포되면 AI의 분석 콜백이 401을 받아 결과가 유실된다. 잡은 `RUNNING`에 남았다가
워치독(APP-73)이 재디스패치하고 결국 `FAILED`가 된다 — 데이터 손상은 없지만 분석이 안 나온다.
AI 반영을 먼저 배포하거나 함께 배포해야 한다. 신설 이슈 본문에 경고로 적는다.

**Q. 동시성·마이그레이션 이슈는?**
없다. 상태 변경도 스키마 변경도 없다.

## 설계

### 필터 체인

```
@Order(0) actuator (health)          — 무변경
@Order(1) internal  /internal/**     — 신설
@Order(2) 기존 체인                   — permitAll("/internal/**") 제거
```

`InternalTokenAuthenticationFilter`(OncePerRequestFilter):

- `X-Internal-Token` 헤더를 읽어 설정값과 `MessageDigest.isEqual`로 상수 시간 비교
- 일치하면 `UsernamePasswordAuthenticationToken("heymoa-ai", null, emptyList())`를 SecurityContext에 넣는다
  (전용 토큰 타입을 만들지 않는다 — 식별자 하나뿐이라 값이 없다)
- 불일치·부재면 컨텍스트를 비운 채 통과시킨다. `authorize(anyRequest, authenticated)`가 막고
  `RestAuthenticationEntryPoint`가 기존 형식의 401(`UNAUTHORIZED`)을 쓴다

체인에는 oauth2Login·oauth2ResourceServer를 걸지 않는다 — internal은 쿠키 인증과 무관하다.

### 계약 표현

`X-Internal-Token`을 **operation 파라미터가 아니라 security scheme**으로 표현한다.

```yaml
components:
  securitySchemes:
    internalToken:
      type: apiKey
      in: header
      name: X-Internal-Token
```

`OpenApi3Normalizer`에 `internalOperations` 집합을 두고 세 경로를 넣는다:

- `security: [{ internalToken: [] }]`
- 공통 401 응답 자동 추가(보호 operation 취급)
- `publicOperations`에서 세 경로를 뺀다

DocsTest의 `requestHeaders(X-Internal-Token)` 스니펫은 **제거**한다 — security scheme과 중복
표현이고, 헤더 누락은 필터가 401로 막으므로 스니펫이 보장하던 것도 필터가 보장한다.

### 삭제

- `InternalApiAccessHandler`, `InternalApiUnauthorizedException`, `GlobalExceptionHandler`의 해당 분기
- 두 컨트롤러 메서드의 `@RequestHeader` 파라미터와 `requireInternalCaller` 호출
- `getInternalWorkspaceNotes_Unauthorized` DocsTest — 공통 401을 normalizer가 붙이므로
  (docs AGENTS.md: "공통 401은 normalizer가 보호 operation에 추가하므로 반복 테스트하지 않는다")

## 테스트

- `InternalTokenAuthenticationFilterTest` (`@WebMvcTest(AnalysisCallbackController)` + `AbstractWebTest`):
  헤더 없음 → 401, 틀린 토큰 → 401, 맞는 토큰 → 204이고 서비스가 호출된다.
  **지금까지 무방비였던 콜백 경로로 검증한다** — 이 이슈의 실제 구멍이다.
- 기존 internal DocsTest 3종은 `application-test.yml`의 실제 토큰(`test-internal-token`)을 실어
  통과해야 한다. 필터가 실제로 도는 경로다(`AbstractWebTest`가 `SecurityConfig`를 import하고
  `AbstractDocsTest`가 `springSecurity()`를 적용한다).
- 생성 스펙에서 세 operation이 `internalToken` security와 401을 갖는지 확인한다.

## 계약·후속

- `docs/contracts/heymoa-ai.openapi.yml`: 콜백도 헤더를 요구한다고 정정
- heymoa-ai 이슈 신설(High, 이민형): 분석 콜백에 `X-Internal-Token` 실기 + **배포 순서 경고**

---

## 구현 중 뒤집힌 결정 (최종 확정, 2026-07-23)

본문은 검토 시점의 기록이다. 아래는 구현·리뷰에서 **반대로** 확정된 항목이고, 코드의 근거는 이 절이다.

| 본문 | 확정 |
|---|---|
| 필터를 `@Component` 빈으로 둔다 | **빈으로 두지 않는다.** Boot는 빈으로 등록된 `Filter`를 서블릿 필터로도 자동 등록한다 — 빈이면 `/internal` 밖 모든 요청에서 한 번 더 돌아, 유효한 토큰이 함께 오면 쿠키 인증으로 세운 주체를 덮어쓸 수 있다. `SecurityConfig`가 internal 체인에서만 직접 만들어 끼운다 |
| normalizer에 `internalOperations` 집합을 두고 세 경로를 등록 | **`/internal/` 경로 접두사로 판정한다.** 필터도 접두사로 걸리므로, 목록을 손으로 관리하면 새 internal 경로의 계약이 실제 인증과 어긋난다 — 이 이슈가 없애려는 "등록을 잊으면 열리는" 구조를 계약 쪽에 다시 만드는 셈이다. 접두사 판정은 `publicOperations`보다 **먼저** 본다 |
| 인증을 `SecurityContextHolder`에만 세운다 | **저장소(`RequestAttributeSecurityContextRepository`)에도 저장한다.** `OncePerRequestFilter`는 ASYNC 재dispatch에서 돌지 않는데 `AuthorizationFilter`는 돌고, 체인이 STATELESS라 복원할 것이 없다 — `/internal`에 SSE·`DeferredResult` 엔드포인트가 하나 생기는 순간 토큰이 맞는 호출이 인가 거부된다. Spring의 `BearerTokenAuthenticationFilter`와 같은 처리다 |

계약 미러(`docs/contracts/heymoa-server.openapi.yml`) 갱신은 plan Task 4에 빠져 있었다 — AGENTS.md ③이
"계약이 바뀌면 같은 PR 흐름에 미러 갱신을 포함한다"고 규정하므로 스텝을 추가하고 반영했다.
