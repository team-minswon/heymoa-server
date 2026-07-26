# APP-206 1단계 로그 감량 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 정상 흐름인 4xx·인증 거절이 전체 스택트레이스를 남기지 않게 해서 CloudWatch ingestion의 기준선을 정상값으로 만든다.

**Architecture:** 로거 호출에서 예외 객체 인자만 뺀다. **메시지는 그대로 남긴다** — 스택을 지우는 것이지 로그를 지우는 것이 아니다. 예상 못 한 실패(`handleException`의 500)는 스택을 유지한다.

**Tech Stack:** Kotlin, SLF4J/Logback, JUnit 5

## Global Constraints

- **커밋 제목은 conventional prefix + 한글 요약** (`refactor: ...`). 번호는 커밋이 아니라 **PR 제목**(`[APP-206] ...`)이 단다
- 코드 주석은 존댓말이 아니라 평서체가 아니라 — 이 레포는 한국어 존댓말을 코드 주석에 쓴다. 기존 주석 문체를 따른다
- 검증: `./gradlew spotlessCheck build`
- `@DisplayName` 금지. 테스트 이름은 backtick 한글 메서드명
- 이 레포는 PR로 병합한다 (skill `pr-flow`)

## 범위 — 1단계만

이 이슈는 3단계다. **1단계(감량)만 이 PR로 한다.**

2단계(측정)와 3단계(도입)는 EC2의 `/var/log/heymoa/`와 AWS 콘솔·자격증명이 필요하다.
에이전트 환경에 자격증명이 없어(`aws pricing` 호출이 `NoCredentials`로 실패) 실행할 수 없다.
감량이 먼저 배포돼야 측정값이 정상 기준선이 되므로 순서상으로도 이것이 먼저다.

## 판정 기준 — 스택트레이스는 예상 못 한 실패에만

| 남기나 | 무엇 | 왜 |
|---|---|---|
| 안 남긴다 | `BaseException` 계열 4xx | `AppErrorType`으로 매핑되는 **예상된 업무 예외**다. 어디서 났는지는 메시지와 요청 경로로 충분하다 |
| 안 남긴다 | 401 `AuthenticationException`, 403 `AccessDeniedException` | 인증 거절은 정상 흐름이다. 보호 API 기본값이 `authenticated`라 대상이 외부 API 전체다 |
| 안 남긴다 | OAuth2 인증 실패 | 사용자가 동의를 취소하는 것도 여기 걸린다 |
| **남긴다** | `handleException`의 500 | 예상 못 한 실패다. 스택이 유일한 단서다 |

## File Structure

| 파일 | 무엇 |
|---|---|
| `common/presentation/api/GlobalExceptionHandler.kt:50` | `BaseException` 스택 제거 |
| `common/presentation/api/security/RestAuthenticationEntryPoint.kt:20` | 401 스택 제거 |
| `common/presentation/api/security/RestAccessDeniedHandler.kt:20` | 403 스택 제거 |
| `common/presentation/api/security/oauth2/OAuth2AuthenticationFailureHandler.kt:24` | OAuth2 실패 스택 제거 |
| `auth/application/RefreshTokensService.kt:51` | 갱신 성공 INFO → DEBUG |

---

### Task 1: 4xx와 인증 거절에서 스택트레이스를 뺀다

**Files:**
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt:50`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/security/RestAuthenticationEntryPoint.kt:20`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/security/RestAccessDeniedHandler.kt:20`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/security/oauth2/OAuth2AuthenticationFailureHandler.kt:24`

**Interfaces:**
- Consumes: 없음
- Produces: 없음. 응답 본문·상태 코드는 바뀌지 않는다 (계약 무변경)

- [ ] **Step 1: `GlobalExceptionHandler`를 고친다**

기존:

```kotlin
        log.warn("BaseException: {}", e.message, e)
```

새로:

```kotlin
        // 예외 객체를 넘기지 않는다. BaseException은 전부 AppErrorType으로 매핑되는 예상된
        // 업무 예외라 스택이 진단에 보태는 것이 없고, 정상 흐름인 403·404·409까지 요청마다
        // 전체 스택을 남겨 로그가 부풀었다. 예상 못 한 실패(아래 handleException의 500)는
        // 그대로 스택을 남긴다.
        log.warn("BaseException: {}", e.message)
```

- [ ] **Step 2: 인증 거절 핸들러 둘을 고친다**

`RestAuthenticationEntryPoint.kt` 기존:

```kotlin
        log.warn("AuthenticationException: {}", authException.message, authException)
```

새로:

```kotlin
        // 인증 거절은 정상 흐름이다. 보호 API 기본값이 authenticated라 만료된 쿠키로
        // 들어오는 요청마다 전체 스택이 쌓였다.
        log.warn("AuthenticationException: {}", authException.message)
```

`RestAccessDeniedHandler.kt` 기존:

```kotlin
        log.warn("AccessDeniedException: {}", accessDeniedException.message, accessDeniedException)
```

새로:

```kotlin
        // 권한 거절도 정상 흐름이다.
        log.warn("AccessDeniedException: {}", accessDeniedException.message)
```

- [ ] **Step 3: OAuth2 실패 핸들러를 고친다**

기존은 마지막 인자로 `exception`을 넘긴다. 그 줄만 뺀다.

```kotlin
        // 사용자가 동의를 취소하는 것도 이 경로다. 예외 이름과 요청 경로면 충분하다.
        log.warn(
            "OAuth2 인증 실패: uri={}, exception={}",
            request.requestURI,
            exception.javaClass.simpleName,
        )
```

- [ ] **Step 4: 500은 그대로인지 확인한다**

`GlobalExceptionHandler`의 `handleException`이 `log.error("Exception: {}", e.message, e)`를
**유지하는지** 눈으로 확인한다. 이것까지 지우면 예상 못 한 실패의 유일한 단서가 사라진다.

- [ ] **Step 5: 빌드한다**

Run: `./gradlew spotlessCheck build`
Expected: 통과. 응답 계약이 안 바뀌므로 DocsTest도 그대로 통과해야 한다

- [ ] **Step 6: 커밋한다**

```bash
git add src/main/kotlin/com/heymoa/common/presentation/api
git commit -m "refactor: 정상 4xx와 인증 거절에서 스택트레이스를 뺀다"
```

---

### Task 2: 갱신 성공 로그를 DEBUG로 내린다

**Files:**
- Modify: `src/main/kotlin/com/heymoa/auth/application/RefreshTokensService.kt:51`

**Interfaces:**
- Consumes: 없음
- Produces: 없음

- [ ] **Step 1: 레벨을 내린다**

기존:

```kotlin
        log.info("리프레시 토큰 재발급 완료: userId={}, sessionId={}", session.userId, session.id)
```

새로:

```kotlin
        // 갱신 성공은 정상 동작이라 사용자당 갱신 횟수만큼 쌓인다. 추적이 필요할 때만
        // 레벨을 내려서 본다. 실패는 InvalidRefreshTokenException으로 WARN에 남는다.
        log.debug("리프레시 토큰 재발급 완료: userId={}, sessionId={}", session.userId, session.id)
```

`prod`의 `com.heymoa` 레벨이 `INFO`라 기본으로는 안 찍히고, 필요할 때 레벨만 내리면 다시 보인다.

- [ ] **Step 2: 빌드한다**

Run: `./gradlew spotlessCheck build`
Expected: 통과

- [ ] **Step 3: 커밋한다**

```bash
git add src/main/kotlin/com/heymoa/auth/application/RefreshTokensService.kt
git commit -m "refactor: 토큰 갱신 성공 로그를 DEBUG로 내린다"
```

---

### Task 3: 리뷰하고 PR을 올린다

**Files:** 없음

- [ ] **Step 1: 전체 검증**

```bash
./gradlew spotlessCheck build
```

- [ ] **Step 2: codex 리뷰**

```bash
codex exec review --base dev
```

P1·P2를 고치고 다시 돌린다.

- [ ] **Step 3: PR을 올린다**

skill [`pr-flow`](../../../.claude/skills/pr-flow/SKILL.md)를 따른다. PR 제목은
`[APP-206] ...` 형식이고 본문은 `.github/pull_request_template.md` 구조다.

**Verification에는 실제로 돌린 것만 체크한다.** 감량 효과의 실측(2단계)은 EC2 접근이
필요해 이 PR에서 못 한다 — Notes에 그렇게 적는다.

- [ ] **Step 4: 이슈에 남긴다**

이슈를 **Done으로 옮기지 않는다.** 3단계 중 1단계만 끝났다. 댓글(④)로 무엇이 남았고 왜
막혔는지 적는다 — 2·3단계는 EC2의 `/var/log/heymoa/`와 AWS 자격증명이 필요하다.
