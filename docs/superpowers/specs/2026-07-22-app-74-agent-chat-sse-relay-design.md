# APP-74 — agent 채팅 세션 + SSE 중계 설계

- Linear: [APP-74](https://linear.app/minswon/issue/APP-74)
- 계약: [agent-chat-flow.md](https://github.com/team-minswon/docs/blob/main/contracts/agent-chat-flow.md), [agent-chat.web-server.asyncapi.yml](https://github.com/team-minswon/docs/blob/main/contracts/agent-chat.web-server.asyncapi.yml), [agent-chat.server-ai.asyncapi.yml], [agent-chat.components.asyncapi.yml](이벤트 단일 출처), [heymoa-ai.openapi.yml] (AgentChatMessageRequest)
- 선행: APP-68(`GetToolAccessTokenHandler`)
- 저장소: heymoa-server (+ docs: web endpoint 경로 /api → /v1 통일)

## 0. 이 이슈가 구현하는 것

server가 유일한 public edge이자 **SSE passthrough 중계자**. web의 유저 메시지를 받아 유저의 연동 도구 단기 토큰을 `toolCredentials`로 동봉해 heymoa-ai에 전달하고, AI가 만든 SSE 이벤트를 **변환 없이** web으로 흘려보내며, 히스토리용으로 유저 메시지와 최종 assistant 메시지만 tee(자기 DB 저장)한다.

## Decisions (자문자답)

| # | 결정 | 근거 |
|---|---|---|
| D1 | web endpoint 전부 `/v1/agent-chats` (계약을 /api→/v1로 수정) | 앱 전체 /v1 관례 일치(사용자 결정). AI 구간은 `/internal/v1/agent-chats/{chatId}/messages` 유지 |
| D2 | webflux 미도입 → AI SSE 소비는 **RestClient 스트리밍(exchange, InputStream)**, web로는 **SseEmitter**(MVC) | 기존 스택이 servlet. RestClient는 이미 사용 중 |
| D3 | 세션 도메인 `AgentChat` + 표시용 메시지 `AgentChatMessage`(role USER/ASSISTANT). full 대화 상태는 AI checkpointer 소유(계약) | 계약: server는 세션 레지스트리 + 표시용 사본만 |
| D4 | tee: 요청 시 유저 메시지 저장, `message_end` 수신 시 assistant content 저장. `error`면 저장 안 함 | 계약(components asyncapi) |
| D5 | toolCredentials는 `GetToolAccessTokenHandler`(APP-68)로 provider별 단기 토큰 조회. **로그 마스킹**, DB·checkpoint 저장 안 함 | 계약 경계 규칙 |
| D6 | SSE는 별도 스레드(TaskExecutor)에서 relay. 컨트롤러는 SseEmitter 즉시 반환 | MVC async SSE 관용구 |

## 1. 도메인

- `AgentChat`(id TSID, userId 13, noteId 13 nullable, title) : AuditableEntity. 정적 팩토리 `create(userId, noteId?, title)`.
- `AgentChatMessage`(id TSID, chatId 13, role enum USER/ASSISTANT, content TEXT) : AuditableEntity. `create(chatId, role, content)`.
- **V8 마이그레이션**: `agent_chats`(FK users, FK notes nullable) + `agent_chat_messages`(FK agent_chats, index(chat_id, created_at)).

## 2. 애플리케이션

- `CreateAgentChatService(userId, command)` → chatId. noteId 있으면 노트 멤버 검증(`NoteAccessHandler`).
- `GetAgentChatMessagesService(userId, chatId)` → 히스토리 목록. 소유자 검증. QueryDao(created_at asc).
- `RelayAgentChatMessageService(userId, chatId, message, sink)` — 소유자 검증 → 유저 메시지 tee → `toolCredentialsHandler.build(userId)` → `agentChatSseClient.stream(chatId, aiRequest, sink)` → 반환된 최종 content가 있으면 assistant tee.
- Handlers: `AppendAgentChatMessageHandler`(메시지 저장, tee 공용), `ToolCredentialsHandler`(provider별 토큰 map, 마스킹), `AgentChatAccessHandler`(chat 소유자 검증, 행 조회).

## 3. 인프라

- `AgentChatSseClient`(RestClient) — `stream(chatId, request, onEvent): String?`
  - `POST {ai.base-url}/internal/v1/agent-chats/{chatId}/messages` (Accept text/event-stream), body `AgentChatMessageApiRequest{message, noteId?, toolCredentials}`.
  - 응답 InputStream을 SSE 프레임(`event:`/`data:` 빈 줄 구분)으로 파싱, 프레임마다 `onEvent(eventName, dataJson)` 호출(passthrough).
  - `message_end` data의 `content`를 반환(정상 종료). `error` 이벤트면 null(assistant tee 안 함).
  - 예외/로그에 toolCredentials·토큰 미포함.

## 4. 프레젠테이션

- `POST /v1/agent-chats` → `AgentChatResponse{chatId, noteId?, title, createdAt}`.
- `POST /v1/agent-chats/{chatId}/messages` (produces `text/event-stream`) → `SseEmitter`. taskExecutor에서 relay 실행, sink = `{ event, data -> emitter.send(SseEmitter.event().name(event).data(data)) }`. 완료 시 `emitter.complete()`, 오류 시 `completeWithError`.
- `GET /v1/agent-chats/{chatId}/messages` → `AgentChatMessagesResponse{messages: [{role, content, createdAt}]}`.

## 5. 로그 마스킹

- toolCredentials map은 로그로 남기지 않는다. `AgentChatSseClient`/relay는 요청 로깅 시 credentials 키 존재 여부만(값 없이) 남기거나 생략. `ToolCredentialsResult`의 `toString`을 마스킹.

## 6. 보안

- `/v1/agent-chats/**` authenticated(기존 anyRequest). SSE도 인증 필요(내부 AI는 permitAll 아님, web edge).

## 7. 테스트

- 단위: `AgentChat`/`AgentChatMessage` 생성 불변식, `ToolCredentialsResult` toString 마스킹.
- IT(`AgentChatSseClientIT`, MockWebServer SSE body): 이벤트 순서대로 onEvent 호출 / message_end content 반환 / error면 null.
- IT(`RelayAgentChatMessageServiceIT`, MockWebServer SSE): 유저+assistant tee 저장 확인, error 시 assistant 미저장, sink로 이벤트 전달, toolCredentials 동봉(요청 body에 반영).
- IT: `CreateAgentChatServiceIT`, `GetAgentChatMessagesServiceIT`(소유자 검증·순서).
- DocsTest(`AgentChatControllerDocsTest`): create(POST)·history(GET) restdocs. SSE relay는 asyncapi 계약(별도), restdocs 미대상 — 대신 relay 동작은 위 IT로 보장.
- 성공 기준: SSE 스트림(AgentChatSseClientIT/RelayIT), 마스킹(ToolCredentials 단위), 히스토리(GetAgentChatMessagesServiceIT + DocsTest).

## 범위 제외
- 세션 목록/삭제/제목수정, 멀티턴 히스토리 재전송(AI checkpointer 소유), 실제 LangGraph agent(APP-76).
