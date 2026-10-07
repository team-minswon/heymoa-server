# 영속 구현의 persistence 모듈 이전 — 구현 기록

- 이슈: APP-989 (PRO-57-I27). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I27-persistence-cut.md`
- 한 회차 118파일이라 분할하지 않았다(350 미만). 커밋 하나

## 변경 목록

| 대상 | 변경 |
|---|---|
| `src/main/kotlin/com/heymoa/*/infra/persistence/**` 116파일 | `persistence/src/main/kotlin/<같은 경로>` 로 `git mv`(내용 변경 0, 패키지 불변) |
| `common/infra/persistence/JpaConfig.kt`(`@EnableJpaAuditing`)·`QuerydslConfig.kt` | 같은 방식으로 이동. `AuditableEntity` 는 이미 core(감사 필드 기반 타입) |
| `BoundaryRuleTest` | 영속 구현(`/infra/persistence/`)의 다른 도메인 Q 클래스 import 를 후방 import·순환 판정에서 제외. `q-join` 종류를 없앰 |
| `boundary/backward-imports.txt` | q-join 11줄 삭제. 남은 항목 0줄(`import` 종류 후방 import 도 이미 0) |
| `UserRepositoryImplIT` | 감사 시각 단언 테스트 1건 추가(아래) |
| `architecture.md`·`AGENTS.md` | 모듈 절에 persistence 소속 추가 |

`persistence/build.gradle.kts` 는 APP-1000 구성 그대로(core 만 의존) 컴파일된다 — 조립 모듈 클래스를 보지 못해 막힌 것이 없다. 로거를 선언한 영속 클래스는 없었다.

## 판단

- **Q 클래스 교차 조인**: 영속 구현이 전부 persistence 로 가므로 도메인 순서 규칙이 볼 대상이 아니다. 규칙 쪽에서 제외하고 목록 11줄을 지웠다. 규칙 자체의 단위 시험(합성 입력 `proposal/infra/persistence/R.kt`)은 이제 「제외됨」을 단언한다(테스트 이름은 그대로).
- **`@QueryProjection` 투영 DTO**: 이 이슈에서 안 옮겼다(영속 분리 이슈 몫). 현재 core 에 남은 것 40파일(`core/src/main/kotlin/com/heymoa/<도메인>/application/dto/`): note(NoteRecordingMetric·Note·NoteParticipant), analysis(MeetingItemRow·KnowledgeNodeOrigin·AnalysisResultView·AnalysisJobRow), transcription(TranscriptSegment), notification(Notification), integration(ToolConnectionStatus), agentchat(AgentChatMessage·AgentChatSummary·ScopeTitle), workspace(Guest·Member·Summary·Invitation·GuestLinkPlan), user(CurrentUserInfo), project(Project·ProjectKnowledgeRows), proposal(CitedSegment·ProposalCitationRow·NoteTranscriptState·TranscriptAnalysisPublishBacklog·ProposalLastCitation·TranscriptSnapshotSegment·ProposalOrigin·ProposalChangeSummary), agentdelegation(AgentDelegationDtos·UsageDtos·MeetingDtos), agentcontext(InternalNoteHeader·InternalTranscriptSegment·InternalWorkspaceNote·InternalTranscriptUpdate), diarization(SpeakerTurn·DiarizationJobStatus·SpeakerSegment·AssignedSpeaker). 그래서 Q 투영 타입은 core KSP 가 만들고 persistence 가 쓴다(컴파일 확인).
- **JPA 감사**: `JpaConfig` 가 persistence 로 갔고 `AuditableEntity` 는 core. 기존 IT 중 `createdAt` 이 채워짐을 확실히 단언하는 것이 없었다(기본값이 `Instant.EPOCH` 라 `isNotNull` 은 무의미). `UserRepositoryImplIT` 에 `저장하면 생성 시각과 수정 시각이 감사 기능으로 채워진다`(EPOCH 이후 단언)를 추가했다.
- core 에서 `JpaRepository`·`EntityManager` 를 언급하는 파일(OutboxEvent·MeetingAxis·DesktopAuthExpiredFlowPort·AgentChatTurn)은 영속 구현이 아니라 도메인·포트라 그대로 뒀다.

## 증거

| 기준 | 결과 |
|---|---|
| `./gradlew :core:build` persistence 없이 | 통과(루트·persistence 와 별도로 실행) |
| clean 전체 `spotlessCheck build` | `BUILD SUCCESSFUL in 4m 10s`(KSP 캐시 삭제 후) |
| 계약 해시 `contract.sh` | 차이 없음 (`openapi3.yml 2f7b0792…`, `asyncapi.yml 56b8892c…`) |
| 컨텍스트 기동·JPQL 검증 | 전체 통합 테스트 통과, 단일 jar 기동 시 `/actuator/health` UP, Flyway 81건 적용 |
| 실행 jar | `BOOT-INF/lib/persistence.jar` 에 `db/migration` 81개·`infra/persistence` 클래스 143개 |
| kover | 루트 선언(`kover(project(":persistence"))`) 이미 있고 `report.xml` 에 영속 패키지 16개 집계 |
| docker build | `deploy/app/Dockerfile` 통과 |
| 인벤토리 | 이동 전(HEAD) 과 이동 후 `inventory.txt` 바이트 동일(`diff` 로 확인). 기준선 `baseline/inventory.txt` 와의 차이는 이전 이슈들의 것 |
| 리스너 | 이동 전후 동일(인벤토리 event-listeners 포함). 기준선과의 차이도 이전 이슈의 것(`@Order`·신규 리스너). 같은 order 리스너 순서 바뀜(SessionDisconnectEvent·TranscriptAnalysisRunCompletedEvent 의 #1/#2)은 **이동 전 HEAD 에서도 이미 같다** — 이 이슈가 만든 것이 아니다 |
| 테스트 목록 | 감소·개명은 이 이슈에서 0건(기준선 대비 사라진 19건은 이전 이슈의 패키지 이동 — `*MetricsTest`). 늘어난 것은 감사 단언 1건 |

## 남은 위험·충돌 가능 파일

- `harness/rules/architecture.md` 14행(모듈 절)·`AGENTS.md` 의 `core/src/main/kotlin/` 표 행: APP-990·1001 과 같은 자리라 충돌 가능
- `src/test/resources/boundary/backward-imports.txt`: 다른 이슈도 줄을 지운다
- 영속 통합 테스트는 아직 조립 모듈 `src/test` 에 있다(I34 몫)
