# PRO-34 스키마 관례 통일과 JSONB 참조 해체 — 구현 순서

- 이슈: [APP-570](https://linear.app/minswon/issue/APP-570)
- spec: docs `docs/app-570/schema-unification:projects/PRO-34-회의-결과-확정과-프로젝트-연결/spec/APP-570/spec.md` @ `c8a59b1` (표 그림은 같은 폴더 `docs/domain-erd.md`)
- 프로젝트 브랜치: `pro-34/회의-결과-확정과-프로젝트-연결` ← `dev`
- APP 브랜치: `refactor/app-570/schema-unification` ← `pro-34/회의-결과-확정과-프로젝트-연결` (ccabe215, APP-462 병합 후)
- 병합: APP → PRO 는 squash (`[APP-570] …` 커밋 하나, `merge-worktree.sh --title`). PRO → `dev` 는 프로젝트 끝에 rebase. docs spec 브랜치는 `docs-commit.sh --land` 로 `docs/pro-34/specs` 에 합친다
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 바뀌는 계약은 `DELETE /v1/notes/{noteId}` 의 409 응답 하나다. `AppErrorType` 값은 생성 계약(`openapi3-server.yml`)에 실리지 않는다(docs 미러에서 `PROJECT_KNOWLEDGE_CONFLICT` 를 찾아 0건 확인). 새 오류 코드는 `ExposedEnumContractTest` 의 값 목록에만 걸리고 그것이 이 테스트의 역할이다. 승인 응답·지식 조회·요약 응답의 필드는 그대로이고 저장 구조만 바뀐다 — `ProjectKnowledgeResponse`·`MeetingApprovalResponse`·`ProjectConceptSummaryResponse` 는 application DTO 에서 변환하므로 DTO 의 모양을 지키면 계약이 지켜진다. AI 계약(`openapi3-ai.yml`)의 callback 수신 모양은 손대지 않는다 — 수신 파서(`ProjectAnalysisCallbackReader`·`ProjectSummaryRequestReader`·`ProjectComparisonApprovalReader`)는 그대로고 저장 자리만 바뀐다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec 의 표는 `ccabe215` 의 V46~V57 열둘을 이어 붙여 센 것이다 — `REFERENCES`·`CHECK` 26곳 중 `CONSTRAINT` 7곳, `TIMESTAMP(3)` 4열, JSONB 8열, `TEXT[]` 2열, CHECK 없는 enum 열 4개. 테스트 파일 수(엔티티 API 를 건드리는 27 + 검토 항목 계열)는 `git grep -l` 로 셌고 아래 "건드리는 것" 에 파일 이름으로 적었다. `ProjectApprovalEffectsReader` 의 main 사용처 0건은 `git grep -ln` 결과다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `application.yml` 이 `ddl-auto: validate` 라 **마이그레이션과 엔티티 매핑은 같은 커밋에서 움직여야** 기동이 된다. 그래서 순서를 표 묶음(aggregate) 단위로 잘랐고 각 단계가 V46 파일과 그 묶음의 엔티티·DAO·테스트를 함께 바꾼다. JSONB 를 읽는 곳은 엔티티 8자리와 `ProjectKnowledgeQueryDaoImpl`(`Expressions.path` 로 JSONB 열을 프로젝션), `MeetingAnalysisSourceQueryDaoImpl`(`mappingResult`)뿐이다. `MeetingReviewItem` 을 쓰는 main 파일 10개는 아래에 적었다. `MeetingApproval.result` 를 읽는 곳은 `ReadMeetingApprovalBasisHandler.replay` 와 `CompleteMeetingApprovalHandler` 둘이다. 테스트 더블은 `ApproveMeetingReviewServiceTest`(MockK) 하나가 `MeetingApprovalResult` 를 만들고, 나머지는 IT 다. `support/fixture/Fixtures` 에는 승인 지식 조각이 없어(현재 `workspace`·`user`·`member`·`project`·`note`·`meetingAnalysis`·`memberWithNote`·`noteOnly`·`addMember`) IT 들이 엔티티 팩토리를 직접 부른다 — `approval_id` NOT NULL 이 되면 그 자리가 전부 승인 조각을 먼저 만들어야 하므로 `Fixtures.meetingApproval` 을 4단계 첫 커밋으로 둔다 |
| 되돌리기 | 복구 비용은 얼마인가 | 미배포다. 코드는 `ccabe215` 로 revert 하면 끝이고, 표는 V46 머리의 되돌리기 절(DROP)로 지운다. 기존 행을 덮는 문장이 없다. 로컬에 `pro-34` 를 적용한 DB 는 V46~V57 체크섬이 남아 새 V46 과 충돌하므로 비우고 다시 만든다 — 테스트는 Testcontainers(`PostgresContainerInitializer`)라 매번 빈 DB 다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문이 없다. 사용자 결정은 spec 에 적혔다 — 순서 열 없음, `note_id` RESTRICT + 409 를 이 이슈에, 이슈를 더 만들지 않음, 조회 전수 대조 제거 |

spec 과 코드가 어긋난 곳은 없다. spec 이 plan 에 맡긴 배치 둘을 아래에서 정한다 — `MeetingReviewItem` 을 엔티티로 바꿀 때 검토본의 `add`·`replace` 를 어떻게 유지하나, 승인 결과(`MeetingApprovalResult`)를 누가 조립하나.

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/resources/db/migration/V46__diarization_mapping_result.sql` … `V57__meeting_approvals.sql` (12) | pro-34 의 마이그레이션 열둘 | 지운다 |
| `src/main/resources/db/migration/V46__pro_34_meeting_results_and_project_knowledge.sql` | (신규) | 열둘의 최종 모양 하나. 머리 주석에 결정(JSONB 해체·순서 열 없음·`note_id` RESTRICT 예외·요약 문장은 요청에)과 되돌리기 절 |
| `diarization/domain/DiarizationJob.kt` | `mappingResult` JSONB 목록 | `@ElementCollection` → `diarization_segment_mappings`, `mappedAt` 열. `completeMapping` 이 찍고 `awaitReview` 가 지운다 |
| `diarization/domain/DiarizationSegmentMapping.kt` | data class | `@Embeddable` |
| `analysis/infra/persistence/MeetingAnalysisSourceQueryDaoImpl.kt` | `job.mappingResult` 를 열어 대조 | `mappedAt != null && outcome == SUCCEEDED` 일 때 매핑 컬렉션을 읽는다. 대조 규칙은 그대로 |
| `analysis/domain/MeetingReviewItem.kt` | data class (인용 목록, 원본 참조 포함) | `@Entity` `meeting_review_items`, PK `item_id`, `@ManyToOne` 없이 `reviewId` 열, 인용은 `@ElementCollection` → `meeting_review_item_citations`, 원본 참조는 `ProposalKey` `@Embedded`(열 `proposal_id`·`proposal_revision`). `ReviewCitation`·`ReviewOriginalProposalRef` 는 `@Embeddable`. `copy(revision = …)` 로 판을 올리던 자리는 도메인 메서드 `replaceWith(next)` 가 값을 옮기고 판을 올린다 |
| `analysis/domain/MeetingReview.kt` | `items` JSONB | `@OneToMany(cascade = ALL, orphanRemoval = true)` `MutableList`. `add`·`replace`·`approve` 의 규칙은 그대로. `replace` 는 같은 값이면 판을 안 올리는 규칙을 `values()` 비교로 유지 |
| `analysis/application/dto/MeetingReviewSnapshot.kt` | 엔티티 목록을 그대로 복사 | 값 객체 `MeetingReviewItemValues` 목록으로 복사(트랜잭션 밖 안전). 소비자(`ProjectComparisonRequestReader`·`ApproveMeetingReviewHandler`·`ActionContext`)는 값 객체를 읽는다 |
| `analysis/application/CreateMeetingReviewService.kt`·`AddMeetingReviewItemService.kt`·`UpdateMeetingReviewItemService.kt`·`ReadMeetingReviewSnapshotHandler.kt`·`presentation/api/MeetingReviewController.kt`·`dto/MeetingReviewResponse.kt`·`dto/ActionContextResponse.kt`·`application/dto/ActionContext.kt` | `MeetingReviewItem` data class 생성·복사 | 엔티티 팩토리·값 객체로 바꾼다. 응답 모양은 그대로 |
| `analysis/infra/persistence/MeetingReviewJpaRepository.kt` | `findByNoteIdForUpdate` | 항목·인용까지 한 번에 읽도록 `@EntityGraph` 또는 fetch join. 잠금은 그대로 |
| `project/domain/KnowledgeReference.kt` | data class | `@Embeddable`. 관계에서 `@AttributeOverrides` 로 `source_*`·`target_*` |
| `project/domain/ApprovedKnowledgeRelation.kt` | `source`·`target` JSONB, `evidenceIds` `TEXT[]` | 임베디드 둘, `approvalId` 열, `evidenceIds` `@ElementCollection` → `approved_knowledge_relation_evidence` |
| `project/domain/ApprovedKnowledgeEvidence.kt` | `originalProposalRef` JSONB | `ProposalKey` `@Embedded`(`proposal_id`·`proposal_revision`), `approvalId` 열 |
| `project/domain/ApprovedKnowledgeItem.kt` | `evidenceIds` `TEXT[]` | `@ElementCollection` → `approved_knowledge_item_evidence`. `revise` 규칙 그대로 |
| `project/domain/ApprovedKnowledgeItemRevision.kt` | `snapshot` JSONB, 변경 직전 값만 | 항목과 같은 값 열 + `approvalId` + `@ElementCollection` → `approved_knowledge_item_revision_evidence`. `capture(item, approvalId)` 를 생성 때와 갱신 뒤에 부른다(모든 판) |
| `project/domain/MeetingApproval.kt`·`MeetingApprovalResult.kt` | `result` JSONB, `replay` 가 result 반환 | `approvalVersion` 열 + `items` `@ElementCollection` → `meeting_approval_items`(임베디드 `MeetingApprovedItem` = 참조 둘). `replay` 는 대조만 하고 결과는 아래 DAO 가 만든다. `MeetingApprovalResult` 는 application/dto 로 옮긴다 |
| `project/application/MeetingApprovalResultQueryDao.kt`·`infra/persistence/MeetingApprovalResultQueryDaoImpl.kt` | (신규) | 승인 ID 로 승인 행·항목·`approval_id` 관계·근거를 ID 오름차순으로 모아 `MeetingApprovalResult` 를 만든다. 최초 승인과 재전송이 같은 조립을 쓴다 |
| `project/application/CompleteMeetingApprovalHandler.kt`·`ApproveMeetingReviewHandler.kt`·`ReadMeetingApprovalBasisHandler.kt`·`WriteApprovedKnowledgeItemHandler.kt`·`WriteApprovedKnowledgeRelationHandler.kt` | 결과를 만들어 저장, 항목 이력은 갱신 직전 | 승인 ID 를 항목 판·관계·근거에 넘긴다. 결과는 커밋 직전 DAO 로 조립. 항목 생성 때 1판 기록 |
| `project/application/ReadProjectKnowledgeHandler.kt` | 전수 대조(근거 존재·끝점·노트 소속·전사 원문·원본 판) | 권한·프로젝트 존재·승인 판 CAS 만 남긴다. `NoteRepository`·`TranscriptSegmentRepository`·`ProposalQueryDao` 의존 제거 |
| `project/infra/persistence/ProjectKnowledgeQueryDaoImpl.kt` | JSONB 열을 `Expressions.path` 로 프로젝션, `TEXT[]` 그대로 | 임베디드 열 프로젝션. 근거 목록은 조인 표를 ID 오름차순으로 따로 읽어 붙인다(N+1 대신 `IN` 한 번) |
| `project/application/dto/ProjectKnowledgeEvidence.kt`·`ProjectKnowledgeRelation.kt`·`ProjectKnowledgeItem.kt` | `@QueryProjection` | 열 구성에 맞춘 생성자. 필드 이름·타입은 그대로라 응답 DTO 는 안 바뀐다 |
| `project/domain/ProjectConceptSummary.kt`·`ProjectSummaryGeneration.kt`·`ProjectSummarySuccess.kt` | `generation`·`lastSuccess` JSONB | 스칼라 열(`generation_request_id`·`generation_error_code`·`generation_unavailable_reason`·`success_request_id`·`success_result_version`·`success_criteria`). `begin`·`succeed`·`fail`·`unavailable` 의 상태 규칙 그대로. 두 data class 는 조회 결과 값 객체로 남긴다(엔티티가 요청 행과 문장 표에서 조립) |
| `project/domain/ProjectSummaryStatement.kt` | (신규) | `@Entity` `project_summary_statements`(request_id, section, title, explanation) + `@ElementCollection` 출처(`project_summary_statement_sources` 는 근거 목록을 가져 `@Entity` `ProjectSummaryStatementSource` 로, 그 근거는 `@ElementCollection` → `project_summary_statement_source_evidence`) |
| `project/application/ReceiveProjectSummaryCallbackService.kt`·`ReadProjectConceptSummaryService.kt`·`ProjectConceptSummaryRepository`(+Impl)·`presentation/api/dto/ProjectConceptSummaryResponse.kt` | 성공을 JSONB 로 저장·읽기 | 성공 시 문장 엔티티 저장, 읽을 때 `success_request_id` 의 문장·요청 행으로 `ProjectSummarySuccess` 조립. 응답 모양 그대로 |
| `project/domain/ProjectAnalysisRequest.kt` | `noteId`·`reviewId`·`reviewRevision` 열 | 매핑 그대로. FK·CHECK 는 마이그레이션에서 |
| `note/application/DeleteNoteService.kt` | 잠근 노트가 기록 중이면 거절 | 승인 기록이 있으면 `NoteApprovedException` 거절. `MeetingApprovalRepository.existsByNoteId` 추가 |
| `note/application/exception/NoteApprovedException.kt` | (신규) | `BaseException` |
| `common/presentation/api/response/AppErrorType.kt`·`GlobalExceptionHandler.kt` | `MEETING_IN_PROGRESS`(409) 옆 | `NOTE_APPROVED`(409, "승인이 끝난 회의는 삭제할 수 없습니다.") 와 `when` 분기 |
| `project/infra/ai/ProjectApprovalEffectsReader.kt` + `ProjectApprovalEffectsReaderTest.kt` | main 사용처 없음 | 지운다 |
| `support/fixture/Fixtures.kt` | 승인 지식 조각 없음 | `meetingApproval(project, note, user, approvalVersion)` 조각. 항목·관계·근거를 만드는 IT 가 이 조각을 먼저 만든다 |
| `support/docs/ExposedEnumContractTest.kt` | `AppErrorType` 값 목록 | `NOTE_APPROVED` 추가 |
| `note/presentation/api/NoteControllerDocsTest.kt`·`NoteControllerApiTest.kt`·`note/application/DeleteNoteServiceTest.kt` | 삭제 성공·기록 중 409 | 승인 뒤 409 케이스 |
| 테스트 (엔티티 API) | `MeetingAnalysisRequestIT`·`MeetingReviewServiceIT`·`ReadActionContextServiceIT`·`ReadMeetingAnalysisSourceServiceIT`·`ActionContextControllerApiTest`·`ActionContextControllerDocsTest`·`MeetingAnalysisCallbackControllerReviewExchangeApiTest`·`MeetingReviewControllerApiTest`·`MeetingReviewControllerDocsTest`·`MeetingReviewDocumentation`·`DiarizationJobStateHandlerIT`·`ReceiveDiarizationResultServiceIT`·`PyannoteWebhookApiTest`·`ApproveMeetingReviewServiceIT`·`ApproveMeetingReviewServiceTest`·`CaptureProjectComparisonRequestServiceIT`·`MeetingApprovalStorageIT`·`ProjectComparisonReadyExchangeIT`·`ReadProjectKnowledgeServiceIT`·`ReceiveProjectSummaryCallbackServiceIT`·`WriteApprovedKnowledgeItemHandlerIT`·`WriteApprovedKnowledgeRelationHandlerIT`·`ApproveMeetingReviewControllerApiTest`·`ApproveMeetingReviewControllerDocsTest`·`ProjectAnalysisCallbackControllerApiTest`·`ProjectKnowledgeControllerApiTest`·`ProjectKnowledgeControllerDocsTest` | 엔티티 팩토리·JSON 모양을 직접 만든다 | 바뀐 팩토리·fixture 로. 단언하는 응답 모양은 그대로여야 한다 — 단언이 바뀌면 계약이 바뀐 것이다 |
| `src/test/resources/fixtures/project-*-exchange/*`·`contracts/meeting-analysis/review-exchange/*` | 실제 교환 원문 | **손대지 않는다.** 바뀌면 수신·응답 모양이 바뀐 것 |

배치 결정 둘.

- `MeetingReviewItem` 은 `MeetingReview` 가 소유하는 엔티티다. 서비스가 항목을 직접 저장하지 않고 검토본의 도메인 메서드를 통해서만 바꾼다(지금과 같은 경계). `reviewId` 는 열로만 두고 양방향 연관을 만들지 않는다.
- `MeetingApprovalResult` 조립은 조회 DAO 다. 승인 트랜잭션 안에서 저장 직후 같은 DAO 로 읽어 응답한다. 저장한 값을 메모리에서 다시 조립하면 재전송 경로와 두 벌이 된다.

## 순서

### 1. 마이그레이션 하나로 합치기 (관례만, 구조는 그대로)

- 바꾸는 것: V46~V57 삭제, `V46__pro_34_meeting_results_and_project_knowledge.sql` 신설. 표·열은 `ccabe215` 와 같은 모양(JSONB·`TEXT[]` 포함)으로 두고 관례만 맞춘다 — 제약 명명, `TIMESTAMP(6)`, enum CHECK 4개, `ALTER` 연쇄 제거, 머리 주석. 엔티티는 안 바뀐다(`validate` 가 정밀도와 제약 이름은 안 본다)
- 검증: `./gradlew test` — 전부 그대로 통과해야 한다. 이 단계에서 빨개지면 관례 적용이 구조를 바꾼 것
- 되돌리기: 이 커밋만 revert

### 2. 화자 매핑 표

- 바꾸는 것: V46 에 `diarization_segment_mappings`·`diarization_jobs.mapped_at`, JSONB 열 제거. `DiarizationJob`·`DiarizationSegmentMapping`·`MeetingAnalysisSourceQueryDaoImpl`. 테스트 `DiarizationJobStateHandlerIT`·`ReceiveDiarizationResultServiceIT`·`PyannoteWebhookApiTest`·`ReadMeetingAnalysisSourceServiceIT`
- 검증: `./gradlew test --tests 'com.heymoa.diarization.*' --tests 'com.heymoa.analysis.application.ReadMeetingAnalysisSourceServiceIT'`
- 되돌리기: 이 커밋만 revert

### 3. 검토 항목 표

- 바꾸는 것: V46 에 `meeting_review_items`·`meeting_review_item_citations`, `meeting_reviews.items` 제거, `approval_request_id` → `approval_id` FK. `MeetingReviewItem` 엔티티화, `MeetingReview`, `MeetingReviewSnapshot` 값 객체, 검토본 서비스·컨트롤러·응답·액션 문맥, `MeetingReviewJpaRepository` fetch. 테스트 `MeetingReviewServiceIT`·`MeetingReviewController*`·`MeetingReviewDocumentation`·`ReadActionContextServiceIT`·`ActionContextController*`·`MeetingAnalysisCallbackControllerReviewExchangeApiTest`·`CaptureProjectComparisonRequestServiceIT`·`ApproveMeetingReviewServiceTest`(값 객체로)
- 검증: `./gradlew test --tests 'com.heymoa.analysis.*' --tests 'com.heymoa.project.application.CaptureProjectComparisonRequestServiceIT'`. 승인 IT 는 4단계까지 빨간 채로 둔다 — 이 단계는 `analysis` 만 초록이면 된다
- 되돌리기: 이 커밋만 revert

### 4. 승인 지식 참조와 계보

첫 커밋은 fixture 다. 그 뒤는 커밋 하나로 간다 — 관계 끝점·근거 출처·조인 표·`approval_id` 는 같은 표를 만지고 `validate` 때문에 따로 초록이 될 수 없다.

- 4a. `Fixtures.meetingApproval` 조각. 검증: `./gradlew compileTestKotlin`
- 4b. V46 에 관계 끝점 열 넷 + 인덱스 둘, 근거 `proposal_id`·`proposal_revision`(FK `uk_proposals_revision`), 조인 표 셋(`approved_knowledge_item_evidence`·`_relation_evidence`·`_item_revision_evidence`), 이력 표 값 열, `approval_id` NOT NULL(관계·근거·이력), `meeting_approvals.approval_version` + `meeting_approval_items`, `result` 제거. 엔티티 `KnowledgeReference`·`ApprovedKnowledgeRelation`·`ApprovedKnowledgeEvidence`·`ApprovedKnowledgeItem`·`ApprovedKnowledgeItemRevision`·`MeetingApproval`, DAO `ProjectKnowledgeQueryDaoImpl`·신규 `MeetingApprovalResultQueryDao`, 핸들러 `Complete*`·`Approve*`·`ReadMeetingApprovalBasis*`·`Write*`, `ReadProjectKnowledgeHandler` 전수 대조 제거. 테스트 `ApproveMeetingReview*`·`MeetingApprovalStorageIT`·`ProjectComparisonReadyExchangeIT`·`ReadProjectKnowledgeServiceIT`·`WriteApprovedKnowledge*HandlerIT`·`ProjectKnowledgeController*`
- 검증: `./gradlew test --tests 'com.heymoa.project.*'` (요약 IT 는 5단계까지 그대로 통과해야 한다 — 이 단계는 요약 표를 안 만진다)
- 되돌리기: 4b 만 revert 하면 4a 는 무해하게 남는다

### 5. 요약 표

- 바꾸는 것: V46 에 `project_concept_summaries` 스칼라 열, `project_summary_statements`·`_sources`·`_source_evidence`, `project_analysis_requests` 의 `note_id`·`review_id` FK 와 purpose CHECK. `ProjectConceptSummary` 와 문장 엔티티, `ReceiveProjectSummaryCallbackService`·`ReadProjectConceptSummaryService`·Repository·응답. 테스트 `ReceiveProjectSummaryCallbackServiceIT`·`ProjectAnalysisCallbackControllerApiTest`·요약 교환 IT
- 검증: `./gradlew test --tests 'com.heymoa.project.*'`
- 되돌리기: 이 커밋만 revert

### 6. 회의 삭제 409 와 죽은 코드

- 바꾸는 것: `NoteApprovedException`·`AppErrorType.NOTE_APPROVED`·핸들러 분기·`DeleteNoteService`·`MeetingApprovalRepository.existsByNoteId`. `ExposedEnumContractTest`·`NoteControllerDocsTest`(409 케이스)·`NoteControllerApiTest`·`DeleteNoteServiceTest`. `ProjectApprovalEffectsReader` 와 그 테스트 삭제
- 검증: `./gradlew test --tests 'com.heymoa.note.*' --tests 'com.heymoa.support.docs.ExposedEnumContractTest'`
- 되돌리기: 이 커밋만 revert

### 7. 빈 DB 기동과 계약 대조

- 바꾸는 것: 코드 없음. 빈 Postgres 에 서버를 기동해 V1~V46 적용을 본다. `./gradlew clean openapi3` 생성물을 `ccabe215` 의 생성물과 diff 해 `DELETE /v1/notes/{noteId}` 의 409 외 차이가 없는지 본다. 차이가 있으면 그 단계로 돌아간다
- 검증: 위 diff 와 기동 로그의 `Successfully applied 46 migrations`
- 되돌리기: 해당 없음

## 마지막 관문

7 뒤에 `./gradlew spotlessCheck build` 를 통째로 한 번 돈다. 그다음 `./gradlew clean openapi3` 로 계약을 다시 만들어 docs 미러(`contracts/specs/openapi3-server.yml`)를 갱신한다 — `contractMirrors` 로 spec 브랜치에 같이 올린다. APP → PRO 는 PR 없이 `merge-worktree.sh` 이므로 CI 는 PRO → `dev` PR 에서야 돈다. 로컬 관문이 유일한 관문이다.

## 안 하는 것

- 목록·상세의 DB 측 페이징, 끝점 일괄 확장, 판 이력 조회 — [APP-568](https://linear.app/minswon/issue/APP-568) 과 형제. 인덱스만 여기서 만든다
- 승인 근거 회의의 실제 삭제 구조 — 이슈 없음(사용자 결정: 지금은 막기만)
- `ProjectKnowledgeUnavailableException`·`PROJECT_KNOWLEDGE_UNAVAILABLE` 제거 — dispatch·callback 수신이 계속 쓴다
- V1~V45 수정, AI 계약·교환 fixture 수정
- 이 이슈에서 새 이슈를 만들지 않는다(사용자 지시)
