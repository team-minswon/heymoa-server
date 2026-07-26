# SSE 응답에 프록시 버퍼링 해제를 붙인다 (APP-229)

추적: [APP-229](https://linear.app/minswon/issue/APP-229)

## 1. 문제

챗봇 답변이 토큰 단위로 흐르지 않고 **한참 뒤에 통째로** 도착했다. 스트리밍의 의미가 없다.

원인은 프로덕션 nginx다. `/ws/`(전사 WebSocket)에는 `proxy_buffering off`가 있는데, agent
채팅 SSE가 매칭되는 `location /`에는 없어서 기본값 `on`이 걸렸다. nginx가 응답을
버퍼(4~8KB)에 모았다가 내보내므로, 답변이 그 크기 안에 들어가면 끝날 때까지 아무것도 안 나간다.

## 2. 이미 한 것과 이 문서가 다루는 것

**nginx 설정은 이미 고쳤다** (2026-07-27, `location /`에 `proxy_buffering off` 추가 후 reload).
증상은 그것으로 사라진다.

이 문서가 다루는 것은 **그 수정이 사라지지 않게 하는 일**이다. nginx 설정은 어느 레포에도
없고 EC2에서 손으로 관리된다. 인스턴스를 재생성하면 그대로 없어진다.

같은 종류의 사고를 이미 겪었다 — [APP-225](https://linear.app/minswon/issue/APP-225)에서
박스에만 있던 설정이 낡은 채로 남아 분석이 100% 실패했다.

## 3. 무엇을 고치나

**heymoa-server가 SSE 응답에 `X-Accel-Buffering: no`를 붙인다.**

nginx는 업스트림 응답에 이 헤더가 있으면 그 응답만 버퍼링하지 않는다. 이 헤더가 존재하는
이유가 정확히 이 상황이다. 클라이언트로 나갈 때 nginx가 헤더를 지우므로 브라우저에는 안 보인다.

| | nginx 설정 | **응답 헤더 (고를 것)** |
|---|---|---|
| 버전 관리 | 안 됨 | **레포에 있다** |
| EC2 재생성 | **사라진다** | 배포와 함께 따라온다 |
| 적용 범위 | REST 전체 | **SSE 응답만** |
| 프록시가 바뀌면 | 다시 설정해야 한다 | 헤더는 표준이라 그대로 먹는다 |

### 3.1 대상

`SseEmitter`를 반환하는 두 엔드포인트다. 전수 확인했고 이 둘뿐이다.

| 엔드포인트 | 컨트롤러 |
|---|---|
| `POST /v1/agent-chats/{chatId}/messages` | `AgentChatController` |
| `POST /v1/notes/{noteId}/chat/messages` | `NoteSharedChatController` |

### 3.2 어떻게

`HttpServletResponse`를 컨트롤러 파라미터로 받아 헤더를 세팅한다. 반환 타입을
`ResponseEntity<SseEmitter>`로 바꾸지 않는다 — 기존 DocsTest가 `SseEmitter` 반환을 전제로
`contentTypeCompatibleWith(TEXT_EVENT_STREAM)`을 검증하고 있고, 계약 문서 생성 경로를
건드릴 이유가 없다.

두 컨트롤러가 같은 일을 하므로 헬퍼 하나를 같은 패키지에 둔다. 이미 두 컨트롤러가 공유하는
SSE 배관(`SseHeartbeat.kt`의 `withHeartbeat`)이 그 자리에 있으므로 새 패키지를 만들지 않는다.

```mermaid
flowchart LR
    A["`AgentChatController`"] --> H["`disableProxyBuffering()`<br/>X-Accel-Buffering: no"]
    B["`NoteSharedChatController`"] --> H
    H --> N["nginx<br/>이 응답만 버퍼링 안 함"]
    N --> W["브라우저<br/>토큰이 흐른다"]
```

### 3.3 `Cache-Control`은 건드리지 않는다

처음에는 `no-cache`를 같이 걸려고 했다. heymoa-ai가 자기 SSE에 걸고 있어서 맞추려던 것이다.
**틀렸다.**

Spring Security가 인증 응답에 이미 `no-cache, no-store, max-age=0, must-revalidate`를 건다.
여기서 `Cache-Control`을 세팅하면 그것을 **덮어써서 `no-store`가 사라진다** — 채팅 본문이
캐시에 저장될 수 있게 된다. 스트리밍을 고치려다 보안 기본값을 낮추는 셈이다.

heymoa-ai에는 그런 기본값을 거는 보안 필터가 없으니 거기서는 필요한 설정이다. **같은 헤더가
두 서비스에서 다른 의미인 것**이고, "저쪽이 하니까 맞추자"가 함정이었다.

테스트는 `no-store`가 살아 있는지를 본다. 우리가 세팅하지 않는 값을 지키는 단언이라 이상해
보이지만, 이 실수가 정확히 그 자리에서 났다.

## 4. nginx 한 줄은 남긴다

헤더가 들어가면 `location /`의 `proxy_buffering off`는 없어도 된다. **그래도 지우지 않는다.**

지우려면 프로덕션 nginx를 한 번 더 건드려야 하고, 얻는 것은 "REST가 다시 버퍼링된다"뿐이다.
이 규모에서 그 차이는 무시할 만하다. 대신 **왜 둘 다 있는지**를 nginx 주석과 코드 주석
양쪽에 남겨, 다음 사람이 한쪽만 보고 "중복이네" 하고 지우지 않게 한다.

## 5. heymoa-ai의 잘못 놓인 헤더

heymoa-ai의 `presentation/api/agent_chats.py`가 `X-Accel-Buffering: no`를 달고 있고, 주석에
*"nginx가 기본으로 응답을 버퍼링해서 토큰이 한꺼번에 도착합니다"*라고 적혀 있다.

**heymoa-ai 앞에는 nginx가 없다.** heymoa-server가 사설 IP로 직접 부른다. 진단은 맞았는데
적용 위치가 한 홉 어긋났다.

**헤더 자체는 지우지 않는다.** 무해하고, 앞에 프록시가 생기면 그때 맞다. 대신 주석을 고쳐
**지금은 걸리는 프록시가 없다는 사실**과 **실제로 필요한 곳은 heymoa-server**라는 것을 적는다.
이건 별도 레포라 이 이슈에서는 문서만 손대고, 코드 변경은 없다.

## 6. 테스트

`MockMvc`로 두 SSE 엔드포인트의 응답 헤더를 검증한다. 기존 DocsTest가 이미 그 자리에 있으므로
단언 두 줄을 더한다 — 새 테스트 클래스를 만들지 않는다.

`X-Accel-Buffering`은 **nginx가 소비하고 지우는 헤더**라 브라우저에서는 확인할 수 없다.
검증은 애플리케이션 응답 수준에서 끝나고, 실제 효과는 프로덕션에서 눈으로 본다.

## 7. 안 하는 것

* nginx 설정을 IaC로 옮기는 작업. 필요하지만 범위가 다르다
* SSE 경로만 별도 `location`으로 분리. 헤더가 그 일을 대신한다
* 첫 토큰 지연(LLM이 응답을 시작하기까지) 개선. 이 이슈는 **흐르지 않는 것**이고 그건 다른 문제다

## 8. 성공 기준

- [ ] 두 SSE 엔드포인트가 `X-Accel-Buffering: no`를 응답에 담는다
- [ ] Spring Security의 `Cache-Control` 기본값(`no-store` 포함)이 그대로 살아 있다
- [ ] 그 사실을 테스트가 지킨다
- [ ] nginx 설정과 코드 양쪽에 왜 둘 다 있는지가 적혀 있다
- [ ] heymoa-ai의 낡은 주석이 사실로 바뀐다
- [ ] `./gradlew spotlessCheck build` 통과
