# SSE 프록시 버퍼링 해제 구현 계획 (APP-229)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** SSE 응답이 프록시에 고이지 않게 하는 설정을 nginx 박스가 아니라 **코드에** 둬서, EC2를 재생성해도 토큰 스트리밍이 살아 있게 한다.

**Architecture:** 두 SSE 컨트롤러가 공유하는 헬퍼 하나가 `X-Accel-Buffering: no`를 응답에 건다. `Cache-Control`은 건드리지 않는다 — Spring Security의 `no-store`를 지우게 된다. 반환 타입은 `SseEmitter` 그대로 두고 `HttpServletResponse`를 파라미터로 받는다.

**Tech Stack:** Kotlin 2.3, Spring Boot 3.5.16 (`SseEmitter`, Spring MVC), MockMvc(DocsTest)

설계: [`../specs/2026-07-27-app-229-sse-proxy-buffering-design.md`](../specs/2026-07-27-app-229-sse-proxy-buffering-design.md)

## Global Constraints

- 커밋 제목은 conventional prefix + 한글 요약. PR 제목만 `[APP-229] …`
- `./gradlew spotlessCheck build`가 게이트다
- 컨트롤러 **반환 타입을 바꾸지 않는다** — 기존 DocsTest가 `SseEmitter` 반환을 전제로 한다
- 프로덕션 nginx의 `proxy_buffering off`를 **지우지 않는다** (spec 4장)

## File Structure

| 파일 | 책임 |
|---|---|
| `agentchat/presentation/api/SseHeartbeat.kt` (수정) | 헤더 헬퍼 하나 추가. 두 컨트롤러가 공유하는 SSE 배관이 이미 여기 있다 |
| `agentchat/presentation/api/AgentChatController.kt` (수정) | 헬퍼 호출 |
| `agentchat/presentation/api/NoteSharedChatController.kt` (수정) | 헬퍼 호출 |
| `AgentChatControllerDocsTest.kt` (수정) | 헤더 단언 추가 |
| `NoteSharedChatControllerDocsTest.kt` (수정) | 헤더 단언 추가 |

새 파일을 만들지 않는다. 헬퍼 하나에 파일 하나를 파면 이 패키지가 `Sse*.kt`로 흩어진다.

---

### Task 1: 헤더 헬퍼와 두 컨트롤러 적용

**Files:**
- Modify: `src/main/kotlin/com/heymoa/agentchat/presentation/api/SseHeartbeat.kt`
- Modify: `src/main/kotlin/com/heymoa/agentchat/presentation/api/AgentChatController.kt`
- Modify: `src/main/kotlin/com/heymoa/agentchat/presentation/api/NoteSharedChatController.kt`
- Test: 기존 두 DocsTest

**Interfaces:**
- Produces: `HttpServletResponse.disableProxyBuffering()` — internal 확장 함수

- [ ] **Step 1: 실패하는 단언을 기존 DocsTest에 넣는다**

`AgentChatControllerDocsTest`의 SSE 성공 케이스(`post("/v1/agent-chats/{chatId}/messages")`)에 두 줄을 더한다.

```kotlin
.andExpect(header().string("X-Accel-Buffering", "no"))
// Cache-Control은 우리가 세팅하지 않는다. Spring Security의 no-store가 살아 있는지만 본다.
.andExpect(header().string("Cache-Control", containsString("no-store")))
```

**`Cache-Control`을 직접 세팅하지 않는다.** Spring Security가 인증 응답에 거는
`no-cache, no-store, max-age=0, must-revalidate`를 덮어써서 `no-store`가 사라진다 — 채팅
본문이 캐시에 저장될 수 있게 된다. 자세한 근거는 spec 3.3에 있다.

`NoteSharedChatControllerDocsTest`의 대응 케이스에도 같은 두 줄을 넣는다.

- [ ] **Step 2: 실패를 확인한다**

Run: `./gradlew test --tests "*AgentChatControllerDocsTest"`
Expected: FAIL — `X-Accel-Buffering` 헤더가 없다

- [ ] **Step 3: 헬퍼를 만든다**

`SseHeartbeat.kt`에 추가한다.

```kotlin
/**
 * 리버스 프록시가 이 SSE 응답을 버퍼링하지 않게 한다 (APP-229).
 *
 * **nginx는 기본으로 업스트림 응답을 버퍼(4~8KB)에 모았다가 내보낸다.** 챗봇 답변이 그
 * 크기 안에 들어가면 끝날 때까지 아무것도 안 나가서, 토큰이 흐르지 않고 통째로 도착한다.
 * `X-Accel-Buffering: no`가 그 응답만 예외로 만든다 — nginx가 읽고 지우므로 브라우저에는
 * 안 보인다.
 *
 * 프로덕션 nginx의 `location /`에도 `proxy_buffering off`가 걸려 있다. **중복이 아니라
 * 이중 안전장치다** — nginx 설정은 어느 레포에도 없어서 EC2를 재생성하면 사라진다.
 * 이 헤더는 배포와 함께 따라온다.
 *
 * **`Cache-Control`은 건드리지 않는다.** 여기서 `no-cache`를 세팅하면 Spring Security가 인증
 * 응답에 거는 `no-cache, no-store, max-age=0, must-revalidate`를 덮어써서 `no-store`가 사라진다.
 */
internal fun HttpServletResponse.disableProxyBuffering() {
    setHeader("X-Accel-Buffering", "no")
}
```

- [ ] **Step 4: 두 컨트롤러가 부르게 한다**

각 SSE 핸들러에 `response: HttpServletResponse` 파라미터를 더하고, `SseEmitter`를 만들기 직전에 `response.disableProxyBuffering()`을 부른다.

- [ ] **Step 5: 통과를 확인한다**

Run: `./gradlew test --tests "*AgentChatControllerDocsTest" --tests "*NoteSharedChatControllerDocsTest"`
Expected: PASS

- [ ] **Step 6: 전체 게이트**

Run: `./gradlew spotlessCheck build`
Expected: PASS

- [ ] **Step 7: 커밋**

```bash
git add src/main/kotlin/com/heymoa/agentchat/presentation/api src/test/kotlin/com/heymoa/agentchat/presentation/api
git commit -m "fix: SSE 응답에 프록시 버퍼링 해제 헤더를 붙인다"
```

---

### Task 2: nginx 주석과 heymoa-ai 주석을 사실에 맞춘다

**Files:**
- Modify: 프로덕션 EC2 `/etc/nginx/sites-available/default` (주석만)
- Modify: `../heymoa-ai/src/heymoa_ai/presentation/api/agent_chats.py` (주석만, 별도 PR)

- [ ] **Step 1: nginx 주석에 코드 쪽 헤더가 있다는 사실을 적는다**

지금 주석은 "이게 없으면 스트리밍이 죽는다"로 읽힌다. 헤더가 들어간 뒤에는 이중 안전장치라는 것을 적어야, 다음 사람이 한쪽만 보고 지우지 않는다.

- [ ] **Step 2: heymoa-ai 주석을 고친다**

*"nginx가 기본으로 응답을 버퍼링해서"*는 맞지만 **heymoa-ai 앞에는 nginx가 없다.** 헤더는 무해하니 남기고, 지금은 걸리는 프록시가 없다는 것과 실제로 필요한 곳은 heymoa-server라는 것을 적는다.

---

## 배포와 검증

- [ ] `dev` 병합 후 EC2에서 `git pull --ff-only origin dev && ./deploy/app/deploy.sh`
- [ ] 응답 헤더 확인 — nginx가 지우므로 **EC2 안에서 8080으로 직접** 봐야 한다
- [ ] 브라우저에서 챗봇 한 턴 — 토큰이 흐르는지 (nginx 설정으로 이미 확인됨. 회귀만 본다)
