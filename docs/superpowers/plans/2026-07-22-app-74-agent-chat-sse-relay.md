# APP-74 agent 채팅 SSE 중계 구현 계획 (inline)

Spec: [2026-07-22-app-74-agent-chat-sse-relay-design.md](../specs/2026-07-22-app-74-agent-chat-sse-relay-design.md)
브랜치: `feature/app-74-agent-채팅-세션-sse-중계`. 신규 `agentchat` 모듈.

## 태스크

### T1. 도메인 + V8
- `agentchat/domain/AgentChat.kt`, `AgentChatMessage.kt`, `AgentChatMessageRole.kt`(USER/ASSISTANT)
- `V8__agent_chats.sql` (agent_chats, agent_chat_messages)
- 단위: 생성 불변식.

### T2. 리포지토리 + QueryDao
- `AgentChatRepository`(save, findByIdAndUserId 소유자 검증), `AgentChatMessageRepository`(save)
- `AgentChatMessageQueryDao`(findByChatId created_at asc, @QueryProjection)

### T3. tool credentials + AI SSE 클라이언트 (infra)
- `ToolCredentialsResult`(map, toString 마스킹) + `ToolCredentialsHandler.build(userId)` (GetToolAccessTokenHandler 소비)
- `AgentChatSseClient`(RestClient streaming) + `AgentChatMessageApiRequest` + SSE 파서
- IT: `AgentChatSseClientIT`(MockWebServer SSE) — onEvent 순서, message_end content, error→null.

### T4. 서비스 + 핸들러
- `AgentChatAccessHandler`(소유자 검증), `AppendAgentChatMessageHandler`(tee 저장)
- `CreateAgentChatService`, `GetAgentChatMessagesService`, `RelayAgentChatMessageService`
- IT: Create/History/Relay(tee user+assistant, error 미저장, credentials 동봉).

### T5. 컨트롤러 + 보안 + DocsTest
- `AgentChatController`(create POST, SSE relay POST, history GET) + presentation DTO + `TaskExecutor`(SSE 스레드)
- 예외 매핑(AgentChatNotFoundException 404 등)
- `AgentChatControllerDocsTest`(create·history). SSE는 asyncapi 계약(restdocs 미대상).

### T6. 검증 + 계약 미러
- `./gradlew build` green, openapi3 → docs 미러(create·history). web-server asyncapi 경로는 이미 /v1로 수정·커밋됨.

## 성공 기준 → 테스트
- SSE 스트림: AgentChatSseClientIT + RelayAgentChatMessageServiceIT. 마스킹: ToolCredentialsResult 단위. 히스토리: GetAgentChatMessagesServiceIT + DocsTest.
