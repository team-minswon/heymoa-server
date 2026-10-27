# 사용자 언어 전달과 회의 언어 고정 구현 순서

- 이슈: [APP-1299](https://linear.app/minswon/issue/APP-1299)
- spec: docs `origin/docs/app-1299/request-language:projects/PRO-66-웹-국제화/spec/APP-1299/spec.md` @ `0c2867ee` (사용자가 확정한 대화별 언어 고정을 포함합니다)
- 생성 계약 미러: docs `origin/docs/app-1299/server-contract:contracts/specs/openapi3-server.yml` @ `67e98694`
- 프로젝트 브랜치: 없음(원격 확인 결과). 저장소 AGENTS.md의 dev 기반 PR 규칙을 적용합니다.
- APP 브랜치: `feature/app-1299-request-language` ← `dev`
- 병합: 로컬 검증과 AI 호환성 확인 뒤 APP → dev PR squash입니다. 배포는 별도입니다.
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | APP-1298의 AI 회신과 계약 브랜치가 채팅 시작·승인 재개·회의 분석 최상위 language를 정의합니다. NULL은 보내지 않습니다. snapshot 응답은 server DocsTest로 생성합니다. |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 성능 수치에 의존하지 않습니다. 현재 요청 작성과 snapshot 조회에 언어가 없음을 코드에서 확인했습니다. |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 회의 시작은 StartTranscriptionSessionService에서 노트를 잠그고 startMeetingBy 뒤 save합니다. NoteEntity의 reflect/toDomain, 분석 ReadMeetingAnalysisSourceHandler, snapshot Querydsl Row와 응답, DispatchAgentChatHandler의 시작·재개 및 테스트 생성자를 수정합니다. |
| 되돌리기 | 복구 비용은 얼마인가 | server를 먼저 되돌리고 notes.language 열은 보존합니다. AI를 되돌리기 전 저장된 분석 본문과 큐 잔여분을 확인해야 합니다. |
| 사람에게 물은 것 | spec의 열린 질문에 답이 났나 | 2026-10-27 사용자 결정으로 채팅은 첫 메시지에서 대화 언어를 고정합니다. 기존 대화와 미설정 사용자는 한국어이며 설정 변경은 새 대화부터 적용합니다. 회의 NULL 필드는 생략합니다. AI 수신만 분리 배포하는 제안은 적용하지 않습니다. |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| core note/domain/Note.kt · persistence NoteEntity | 시작자만 최초 기록합니다 | 최초 시작에 nullable Language를 함께 기록하고 복원·저장합니다 |
| persistence db/migration | 노트 언어 열이 없습니다 | 시각 기반 신규 마이그레이션으로 nullable language 열을 추가합니다. 백필하지 않습니다 |
| core MeetingStarterHandler · StartTranscriptionSessionService | 시작과 시작자 표시 조회가 분리돼 있습니다 | 시작 때 계정 언어를 읽어 도메인 시작 메서드에 전달합니다. 표시 조회는 쓰지 않습니다 |
| core AgentChat · AgentChatTurnCreationHandler · persistence AgentChatEntity/Repository | 대화 언어가 없습니다 | 첫 메시지의 조건부 갱신으로 언어를 고정합니다. 기존 대화는 DB 기본값 ko, 새 대화는 최초 메시지 전 NULL입니다 |\n| core DispatchAgentChatHandler · 요청 DTO | 언어를 보내지 않습니다 | 첫 메시지 생성 트랜잭션에서 agent_chats.language를 NULL일 때만 고정하고 시작·재개는 저장된 대화 언어를 보냅니다 |
| core MeetingAnalysisSource · ReadMeetingAnalysisSourceHandler · api MeetingAnalysisPayloadFactory | 노트 언어를 읽지 않습니다 | 캡처 본문 최상위에 저장 언어를 포함하며 inputs는 보존합니다 |
| core snapshot DTO/service · persistence Row/DAO · api snapshot Response | 언어가 없습니다 | 같은 노트 언어를 읽고 NULL일 때 해당 필드만 생략합니다 |
| 테스트 · InternalTranscriptAnalysisControllerDocsTest | 기존 한국어 계약을 검증합니다 | 영어와 NULL, 재개·계정 변경 불변성과 실제 전송 JSON을 검증합니다 |

## 순서

### 1. 회의 언어 저장과 최초 시작 연결

- 바꾸는 것: 도메인 최초 시작 분기, JPA 변환·매핑, 마이그레이션, 시작 Handler 연결입니다.
- 검증: `./gradlew :core:test --tests '*NoteTest' :test --tests '*StartTranscriptionSessionServiceIT' --tests '*NoteRepositoryIT'`
- 되돌리기: 코드 revert 후 열을 남깁니다. 저장된 언어는 추정으로 변경하지 않습니다.

### 2. 채팅·분석·실시간 언어 전달

- 바꾸는 것: 채팅 최초 메시지의 언어 확정과 시작/재개 시 저장 언어 조회, 분석 캡처 최상위 필드, snapshot 조회부터 응답까지 언어 전달입니다.
- 검증: `./gradlew :test --tests '*DispatchAgentChatHandlerTest' --tests '*AgentChatAiClientIT' --tests '*MeetingAnalysisPayloadFactoryTest' --tests '*MeetingAnalysisRequestIT' --tests '*InternalTranscriptAnalysisControllerApiTest'`
- 되돌리기: 전송 코드를 revert합니다. 이미 캡처된 본문은 유지되므로 AI 구버전 복귀 시 잔여 요청 확인이 필요합니다.

### 3. 계약 생성과 최종 검증

- 바꾸는 것: snapshot DocsTest에 선택 필드를 문서화하고 영어 응답과 NULL 생략을 확인합니다. 생성 계약을 docs 미러용 산출물로 준비합니다.
- 검증: `./gradlew clean openapi3` 후 생성된 snapshot 스키마와 경로 수를 확인합니다.
- 되돌리기: server 계약 미러와 구현을 같이 되돌립니다.

## 마지막 관문

구현 완료 후 `./gradlew spotlessCheck build`를 한 번 통째로 실행합니다. 계약 생성 전에 clean이 필요하므로 `./gradlew clean openapi3`를 먼저 실행합니다. AI 영어 처리 완료 후 짝 검사를 별도로 수행하며, 서버 단독 성공으로 왕복 검증을 대신하지 않습니다.

## 안 하는 것

AI 프롬프트·언어별 조립(APP-1298), 채팅 제목, 노트 삭제 재연결, 프로젝트 분석, Soniox 언어 힌트, 기존 회의 백필과 운영 배포는 포함하지 않습니다.
