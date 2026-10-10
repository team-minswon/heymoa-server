# Porting map: APP-927 + APP-938 (agent internal API + card scope) → modular dev (e3029f2a)

- OLD = `.worktrees/app-938`, the feature is `git diff 84860654 HEAD` (171 files). 84860654 is an ancestor of NEW; there are 89 commits between them.
- NEW = `.worktrees/dev-ref` (origin/dev e3029f2a).
- Path shorthands used below. Every package stays `com.heymoa.<domain>.<layer>`; only the module folder changes.
  - `C/` = `core/src/main/kotlin/com/heymoa/`
  - `P/` = `persistence/src/main/kotlin/com/heymoa/`
  - `A/` = `api/src/main/kotlin/com/heymoa/`
  - `R/` = root `src/main/kotlin/com/heymoa/` (resources: `src/main/resources/`)
  - `CT/` = `core/src/test/kotlin/com/heymoa/`, `AT/` = `api/src/test/kotlin/com/heymoa/`, `RT/` = root `src/test/kotlin/com/heymoa/`
  - `CTF/` = `core/src/testFixtures/kotlin/com/heymoa/`, `PTF/` = `persistence/src/testFixtures/kotlin/com/heymoa/`
- Labels: "(verified)" means I opened the file in NEW. "(guess)" means it is not verified.

---

## 1. How NEW dev splits things

| Concern | NEW rule | Concrete example in NEW |
|---|---|---|
| **Domain model vs JPA entity** | The domain model lives in `core` and has no JPA. Its `id` is `String?` and stays null before save. Audit times are null or `Instant.EPOCH` before save. The model has `restore(...)`. The entity is `<Model>Entity` in `persistence`, extends `AuditableJpaEntity`, and has companion `from(model)`, `toDomain()`, and `reflect(model)` for mutable columns only. **No dirty checking**: services must call `repo.save(model)` and use the returned instance. Columns written only by conditional UPDATE are read-only in the model and not touched by `reflect`. | `C/agentchat/domain/ToolApproval.kt` ↔ `P/agentchat/infra/persistence/ToolApprovalEntity.kt` (reflect copies only `status` and `resolvedAt`). `C/project/domain/ProjectTaskRevision.kt` ↔ `P/project/infra/persistence/ProjectTaskRevisionEntity.kt` (append-only, no reflect). |
| **Repository/Dao interface vs impl** | The interface is in `C/<d>/application/` (`XRepository`, `XQueryDao`). The impl is `P/<d>/infra/persistence/XRepositoryImpl` plus `XJpaRepository : JpaRepository<XEntity,…>`. JPQL uses the entity name (`update ToolApprovalEntity a …`). Q-types are `QXEntity`. `@QueryProjection` goes on `…Row` in persistence; the port returns a plain `…Projection`. | `C/agentchat/application/ToolApprovalRepository.kt`, `P/agentchat/infra/persistence/ToolApprovalRepositoryImpl.kt` and `ToolApprovalJpaRepository.kt`. `ScopeQueryDaoImpl` imports `QNoteEntity.Companion.noteEntity`. |
| **Ports between domains / to adapters** | A lower domain must not import a higher one; break such edges with a port in the lower layer (`shared/application`) whose impl lives in the higher domain. Calls from application to an adapter go through an `XxxPort` in the using domain's `application`. Port DTOs go in `application/dto`. | `C/shared/application/ProjectReader.kt` → `ProjectView` (NoteAccessHandler now returns `ProjectView`, not `Project`). `C/agentchat/application/AgentChatAiPort.kt` (DispatchAgentChatHandler uses it, not `AgentChatAiClient`). `C/shared/application/MeetingReviewLifecycle.kt` (replaces `analysis.infra.MeetingReviewLifecycleLog`). |
| **Controllers / DTOs** | `A/<d>/presentation/api/` and `…/dto/`. Return type is always `ResponseEntity<AppResponse<T>>`. | `A/analysis/presentation/api/MeetingReviewController.kt`, `A/agentcontext/presentation/api/dto/InternalNoteContextResponse.kt` |
| **Exception handler / AppErrorType** | Both are api-owned `common` files. | `A/common/presentation/api/GlobalExceptionHandler.kt` (`handleBaseException` with an inline `when`), `A/common/presentation/api/response/AppErrorType.kt` |
| **Domain exceptions** | `C/<d>/application/exception/`. Base class is `com.heymoa.shared.domain.BaseException` (was `common.domain`). | `C/note/application/exception/NotWorkspaceMemberException.kt` |
| **AOP aspect / web config** | Goes with its only user, the `api` module, in a presentation package. `api/build.gradle.kts` does **not** declare aspectj today. Only the root has `spring-boot-starter-aspectj`, and rule `modules`: "declare deps in the using module" means api must declare it. | (No `@Aspect` exists in `api` yet. Resilience4j's aspect comes via the root.) |
| **Flyway migrations** | `persistence/src/main/resources/db/migration/` only. Never use the old root path, because `classpath:db/migration` reads both. Name is `V{yyyyMMdd}_{HHmm}__slug.sql`; `out-of-order: true`. **Latest in NEW: `V20261009_1355__paging_indexes.sql`** (before it: `V20261007_1658__workspace_agent_access.sql`). | |
| **Properties** | If application code reads it: `C/shared/infra/` (core). Otherwise: the using module's `infra/`. Discovered by `@ConfigurationPropertiesScan` on `R/Application.kt`, and on `AT/ApiSliceApplication.kt` for the slice. | `C/shared/infra/InvitationRateLimitProperties.kt`, `C/shared/infra/AgentChatTurnWatchdogProperties.kt` |
| **Metrics** | If application code calls it, it is not in `infra`. It goes in `shared/infra` if it takes no domain type, otherwise in `<d>/application`. | `C/agentchat/application/AgentChatMetrics.kt` (moved from `agentchat.infra`), `C/workspace/application/WorkspaceInvitationMetrics.kt`, `C/shared/infra/OutboxMetrics.kt` |
| **Email (today)** | The port is in core and the adapters are in api. | `C/workspace/application/SendInvitationEmailHandler.kt` (interface + `InvitationEmail`). `A/workspace/infra/email/{Ses,Logging}InvitationEmailSender.kt`, `InvitationEmailContent.kt`, `InvitationEmailProperties.kt`. `A/workspace/application/InvitationEmailConsumer.kt` lives in **api** because it catches AWS SDK exceptions. Template: `src/main/resources/templates/email/invitation.html` (root). |
| **Tests** | Unit tests with no Spring (Kotest/MockK) go in the target's module, e.g. `CT/…`. `*IT`, `*ApiTest`, `*AcceptanceTest`, persistence ITs, and source-reading rule tests go in root `RT/`. `*DocsTest` goes in `AT/` (shared `AbstractWebTest` slice; new controller deps are added to its `@MockkBean(types=…)`/`@Import`, never on the test class). Fixtures: `PTF/support/fixture/Fixtures.kt` (entity saves) and `CTF/support/docs/DocsFixtures.kt` (doc constants). Legacy unit tests whose targets moved to api or realtime stay in `RT/`. | `AT/support/docs/AbstractWebTest.kt`, `RT/support/AbstractIntegrationTest.kt`, `CT/agentchat/application/ToolApprovalResolutionHandlerTest.kt`, `RT/agentchat/application/DispatchAgentChatHandlerTest.kt` (legacy root) |
| **Contract** | `./gradlew clean openapi3` (the `:api:openapi3` snippets get copied to root `build/api-spec/openapi3.yml`). The docs-repo mirror moves in the same flow (skill `pr-flow`). | |

### Boundary tests that will judge the port (all in `RT/support/`, allowlists in `src/test/resources/boundary/`)

- **`BoundaryRuleTest`** checks domain-to-domain imports in all modules' `src/main`. The import line is read even if only used in KDoc.
  - **What it enforces:**
    - No backward import along `LAYER_ORDER = shared, common, user, outbox, workspace, integration, auth, notification, note, proposal, transcription, diarization, analysis, project, agentchat, agentcontext, agentdelegation`.
    - No cycles.
    - Every domain folder must be classified.
    - `@Entity`/`@MappedSuperclass`/`@Embeddable` must be inside the `persistence` module.
  - **Exemptions:** `common/presentation/**` is not judged. Cross-domain `Q*` imports inside `infra/persistence` are exempt. `note`+`transcription` form one unit.
  - **`backward-imports.txt` is EMPTY.** Its rule is "only shrink", so any new backward edge fails the build.
- **`ModuleBoundaryRuleTest`** checks layers *within* a module:
  1. `domain`/`application` must not import `presentation` (no allowlist).
  2. `presentation` must not import a non-`shared` `infra` type, except for lines in `presentation-infra-imports.txt` (shrink-only). Types that physically live in `core` are exempt.
  3. Core `domain`/`application` must not import any non-`shared` `infra` (no allowlist).
  4. `realtime` must not import agent, analysis or project packages.
- **`CommonOwnershipRuleTest`**: every file under `com/heymoa/common/**` must be listed in `common-ownership.txt` with an owner (`shared|persistence|api|assembly`).
  - Only `api`-owned common files may import domains.
  - No `application` file may import `common.infra.*`.
  - `common` is being dismantled ("새 공용 타입을 두지 않습니다"), so **don't create new files under `common`**.
- **`PackageLayoutTest`**:
  - `@RestController` files must be under `/presentation/api/`, `@Scheduled` under `/presentation/scheduler/`, `@SqsListener` under `/presentation/consumer/`.
  - No `*Service` may inject another `*Service` (constructor regex).
  - No `Instant.now()` anywhere in main.
  - `@Scheduled` pool names must resolve.
- Also relevant:
  - `PersistenceEntityOpenTest`: entities and embeddables must be non-final.
  - `BaseExceptionMappingTest` (`RT/common/presentation/api/`) reads the `when` block of `handleBaseException` by string anchors `"val errorType = when (e) {"` … `"val status = errorType.status.value()"`. Every `BaseException` subclass must appear there.
  - `ExposedEnumContractTest` (`AT/support/docs/`).
  - `ApplicationYamlTest` (root).
  - CI "Check migration versions" fails on duplicate versions.

---

## 2. File-by-file map

**Placement decision forced by `BoundaryRuleTest` (see Hazard H1).** OLD put each `/internal/v1/**` controller in its owning domain (`note`, `project`, `analysis`, `diarization`, `notification`, `proposal`, `workspace`). Those controllers import `agentchat.*` (annotations, `AgentWriteResponse`, `AgentScopeTarget`, …), which is a backward import, and the allowlist is empty. The recommended fix, used in the table below:

- Put **all internal agent controllers in package `com.heymoa.agentchat.presentation.api`** in the api module. agentchat sits above every target domain, so all of their imports point forward.
- Two DTOs import `AgentBatchItems`; move them to `agentchat/presentation/api/dto`.
- Every other agent-specific DTO can stay in its owning domain's `presentation/api/dto`, because they don't import agentchat.
- The alternative is to move the contract enums, annotations and DTOs to `shared`. That is heavier, and `shared` has no presentation layer.

### Main: agentchat

| OLD path (root `src/main/kotlin/com/heymoa/…`) | NEW location | Needs rework |
|---|---|---|
| agentchat/application/AgentApiAccessHandler.kt (new) | `C/agentchat/application/AgentApiAccessHandler.kt` | Uses `ToolApproval.approvedForWrite`, `requestedByUserId`, `turnId`, `tool`, `toolApprovalRepository.bindRequest`, `agentChatTurnRepository.findLiveByChatId`, `WorkspaceAccessHandler.requireMember` (all exist, verified). Import `BaseException` from `shared.domain`. |
| agentchat/application/AgentApprovalExecutionHandler.kt (new, includes `ExecutionResponse`) | `C/agentchat/application/AgentApprovalExecutionHandler.kt` | `TransactionTemplate`/`PlatformTransactionManager` are fine in core (`api("org.springframework:spring-tx")`, verified). |
| agentchat/application/AgentApprovalExecutionRepository.kt (new) | `C/agentchat/application/AgentApprovalExecutionRepository.kt` | Return the domain model, not the entity. |
| agentchat/application/AgentChatTurnCreationHandler.kt (mod) | modify `C/agentchat/application/AgentChatTurnCreationHandler.kt` | NEW added `agentChatRepository.save(chat)` before `touch`; keep it. `noteRepository.findById(...)` returns the domain `Note`; `it.id!!` and `meetingStatus` exist. agentchat → note/analysis imports point forward, so they are OK. |
| agentchat/application/AgentScopeHandler.kt (new, includes `AgentScope`) | `C/agentchat/application/AgentScopeHandler.kt` | None (uses `messageRepository.findUserMessageByTurnId` and `ScopeQueryDao`). |
| agentchat/application/DispatchAgentChatHandler.kt (mod) | modify `C/agentchat/application/DispatchAgentChatHandler.kt` | NEW injects `AgentChatAiPort` (not `AgentChatAiClient`) and imports request DTOs from `agentchat.application.dto`. `AgentChatTurnContextProperties` must come from `shared.infra`: importing `agentchat.infra` from core application fails ModuleBoundaryRuleTest. |
| agentchat/application/ResolveToolApprovalService.kt (mod) | modify `C/agentchat/application/ResolveToolApprovalService.kt` | One-line change: `validateAndClaim(…, decision)`. |
| agentchat/application/ScopeQueryDao.kt (mod) | modify `C/agentchat/application/ScopeQueryDao.kt` | Add `findProjectIdsOfNotes`. |
| agentchat/application/ToolApprovalRepository.kt (mod) | modify `C/agentchat/application/ToolApprovalRepository.kt` | `claimForResolution(id, decision)` and `bindRequest`. |
| agentchat/application/ToolApprovalResolutionHandler.kt (mod) | modify `C/agentchat/application/ToolApprovalResolutionHandler.kt` | Identical in NEW apart from this diff (verified). `question.noteStates` needs the new domain field; `question.createdAt` is a non-null `Instant`. |
| agentchat/application/dto/ClaimedApproval.kt (mod) | modify `C/agentchat/application/dto/ClaimedApproval.kt` | As in OLD. |
| agentchat/application/exception/AgentApprovalInvalidException.kt | `C/agentchat/application/exception/` | `shared.domain.BaseException`. Needs an `AppErrorType` mapping. |
| agentchat/application/exception/AgentScopeDeniedException.kt | `C/agentchat/application/exception/` | Same as above. |
| agentchat/domain/AgentApprovalExecution.kt (`@Entity` + `@Embeddable` id) | **split**: `C/agentchat/domain/AgentApprovalExecution.kt` (plain class: approvalId, itemKey, statusCode, response; `SINGLE_ITEM_KEY`) + `P/agentchat/infra/persistence/AgentApprovalExecutionEntity.kt` (+ composite id embeddable, e.g. `AgentApprovalExecutionKeyEmbeddable` — naming is a guess, NEW uses `…Embeddable`/`…Columns`) | Insert-only by native SQL, so `toDomain()` only and no `from`/`reflect`. Must be non-final (allOpen). |
| agentchat/domain/AgentChatMessage.kt (mod: `noteStates` column) | modify `C/agentchat/domain/AgentChatMessage.kt` **and** `P/agentchat/infra/persistence/AgentChatMessageEntity.kt` | Domain: add `noteStates: List<NoteState>?` to the private ctor, `createUser(..., noteStates = emptyList())` and `restore`. Entity: `@JdbcTypeCode(JSON) @Column(name="note_states", columnDefinition="jsonb")` plus `from`/`toDomain`. The insert-only entity has no `reflect`. |
| agentchat/domain/AgentScopeTarget.kt | `C/agentchat/domain/` | None. |
| agentchat/domain/AgentWriteOperation.kt | `C/agentchat/domain/` | None. The `toolName` values are the AI contract. |
| agentchat/domain/AgentWriteTargetKind.kt | `C/agentchat/domain/` | Pin it in `ExposedEnumContractTest`. |
| agentchat/domain/NoteState.kt | `C/agentchat/domain/` | Import `MeetingAnalysisFlowStatus` from **`shared.domain`** (moved). `note.domain.MeetingStatus` is unchanged. |
| agentchat/domain/ToolApproval.kt (mod: `decision`, `requestHash`, `approvedForWrite`) | modify `C/agentchat/domain/ToolApproval.kt` **and** `P/agentchat/infra/persistence/ToolApprovalEntity.kt` | Domain: add read-only `decision: String?` and `requestHash: String?` to the ctor and `restore`, plus `approvedForWrite`. Entity: columns `decision` (20) and `request_hash` (64), written only by conditional UPDATE. Mark them `insertable=false, updatable=false` or at least leave them out of `reflect` (rule: write-only columns). `toDomain` must pass them. |
| agentchat/infra/AgentApiMetrics.kt | **`C/agentchat/application/AgentApiMetrics.kt`** | It takes the domain type `AgentWriteOperation` and is called from presentation, so it goes in `application` (like `AgentChatMetrics`). In `agentchat.infra` it would fail ModuleBoundaryRuleTest (presentation → infra). |
| agentchat/infra/AgentBatchWriteProperties.kt | **`C/shared/infra/AgentBatchWriteProperties.kt`** | Read by an api-module DTO validator. `shared.infra` is exempt from the presentation → infra rule. |
| agentchat/infra/AgentChatTurnContextProperties.kt | **`C/shared/infra/AgentChatTurnContextProperties.kt`** | Read by core application code (`DispatchAgentChatHandler`). |
| agentchat/infra/ai/dto/AgentChatMessageApiRequest.kt (mod) | modify **`C/agentchat/application/dto/AgentChatMessageApiRequest.kt`** | Moved to the port DTO package. Add `@JsonInclude(NON_NULL)`, `noteStates`, `requestedAt`. `jackson-annotations` is already a core dependency. |
| agentchat/infra/ai/dto/ResumeApprovalApiRequest.kt (mod) | modify **`C/agentchat/application/dto/ResumeApprovalApiRequest.kt`** | Same as above. |
| agentchat/infra/persistence/AgentApprovalExecutionJpaRepository.kt | `P/agentchat/infra/persistence/` | `JpaRepository<AgentApprovalExecutionEntity, <IdEmbeddable>>`. The native SQL is unchanged. |
| agentchat/infra/persistence/AgentApprovalExecutionRepositoryImpl.kt | `P/agentchat/infra/persistence/` | `find` returns `entity.toDomain()`. |
| agentchat/infra/persistence/ScopeQueryDaoImpl.kt (mod) | modify `P/agentchat/infra/persistence/ScopeQueryDaoImpl.kt` | Use `noteEntity` (`QNoteEntity`) instead of `QNote.note`. |
| agentchat/infra/persistence/ToolApprovalJpaRepository.kt (mod) | modify `P/agentchat/infra/persistence/ToolApprovalJpaRepository.kt` | JPQL entity name is now `ToolApprovalEntity`. Add `a.decision = :decision`, `a.decision = null`, and `bindRequest`. |
| agentchat/infra/persistence/ToolApprovalRepositoryImpl.kt (mod) | modify `P/agentchat/infra/persistence/ToolApprovalRepositoryImpl.kt` | As in OLD. |
| agentchat/presentation/api/AgentApi.kt (annotations) | `A/agentchat/presentation/api/AgentApi.kt` | None. |
| agentchat/presentation/api/AgentApiAspect.kt | `A/agentchat/presentation/api/AgentApiAspect.kt` | **Add `implementation("org.springframework.boot:spring-boot-starter-aspectj")` to `api/build.gradle.kts`.** Import `BaseException` from `shared.domain` and `AgentApiMetrics` from `agentchat.application`. Needs `GlobalExceptionHandler.errorTypeOf` (H6). |
| agentchat/presentation/api/AgentWriteRunner.kt | `A/agentchat/presentation/api/AgentWriteRunner.kt` | Calls `exceptionHandler.handleBaseException(e, request)`, which exists. Import `shared.domain.BaseException`. |
| agentchat/presentation/api/dto/AgentBatchItems.kt | `A/agentchat/presentation/api/dto/` | Import properties from `shared.infra`. |
| agentchat/presentation/api/dto/AgentBatchWriteResponse.kt | `A/agentchat/presentation/api/dto/` | None. |
| agentchat/presentation/api/dto/AgentWriteResponse.kt | `A/agentchat/presentation/api/dto/` | None. |

### Main: agentcontext, analysis, common

| OLD path | NEW location | Needs rework |
|---|---|---|
| agentcontext/application/GetInternalNoteContextService.kt (mod) | modify `C/agentcontext/application/GetInternalNoteContextService.kt` | NEW only changed imports to `shared.domain.*`. Apply the hunk as-is. |
| agentcontext/application/dto/InternalNoteContextResult.kt (mod) | modify `C/agentcontext/application/dto/…` | As-is. |
| agentcontext/presentation/api/dto/InternalNoteContextResponse.kt (mod) | modify `A/agentcontext/presentation/api/dto/…` | As-is. |
| analysis/application/AddMeetingReviewItemHandler.kt (new; logic pulled out of the service) | `C/analysis/application/AddMeetingReviewItemHandler.kt` | **Re-extract from NEW's `AddMeetingReviewItemService`, not from OLD.** NEW injects `reviews: MeetingReviewRepository`, ends with `MeetingReviewSnapshot.of(reviews.save(review))`, uses the `MeetingReviewLifecycle` port, and gets `MeetingAnalysisRegion`/`ProposalKind` from `shared.domain`. |
| analysis/application/AddMeetingReviewItemService.kt (mod → delegate) | modify `C/analysis/application/AddMeetingReviewItemService.kt` | Delegate to the handler. Drop `reviews` from the service ctor, because the handler saves. |
| analysis/application/AssigneeHandler.kt (mod: `shown()`) | modify `C/analysis/application/AssigneeHandler.kt` | Unchanged in NEW (verified). Add `shown` as-is. |
| analysis/application/BatchPatchMeetingReviewItemsService.kt | `C/analysis/application/` | Each `patch` → `revise` now saves (see the next row). Repeated `save` of the same locked model instance is the allowed pattern. Use the returned snapshot (H5). |
| analysis/application/GetNoteTidyStatusService.kt | `C/analysis/application/` | Deps exist (verified): `NoteAccessHandler.requireNoteMember`, `MeetingReviewRepository.findByNoteId`, `TranscriptQueryDao.findAllByNoteId`, `SpeakerAssignmentRepository.findAssignedByNoteId`, `MeetingReview.approvalId/items`. analysis → diarization/transcription/note point forward. |
| analysis/application/PatchMeetingReviewItemHandler.kt (logic pulled out of UpdateMeetingReviewItemService) | `C/analysis/application/` | **Re-extract from NEW's `UpdateMeetingReviewItemService`**: `reviews.save(review)` before the snapshot, the `MeetingReviewLifecycle` port, and `shared.application.reject`. |
| analysis/application/UpdateMeetingReviewItemService.kt (mod → delegate) | modify `C/analysis/application/UpdateMeetingReviewItemService.kt` | Delegate. Don't drop the save that NEW added; it now lives in the handler. |
| analysis/application/dto/AddMeetingReviewItemCommand.kt | `C/analysis/application/dto/` | `ProposalKind` comes from `shared.domain`. |
| analysis/application/dto/NoteTidyStatus.kt | `C/analysis/application/dto/` | None. |
| analysis/application/dto/PatchMeetingReviewItemCommand.kt | `C/analysis/application/dto/` | `FieldPatch` comes from `shared.application`. |
| analysis/presentation/api/InternalAnalysisAgentController.kt | **`A/agentchat/presentation/api/InternalAnalysisAgentController.kt`** | H1 relocation. |
| analysis/presentation/api/MeetingReviewController.kt (mod: use the assembler) | modify `A/analysis/presentation/api/MeetingReviewController.kt` | Unchanged in NEW (verified). Apply as-is. Also add `MeetingReviewResponseAssembler` to `AbstractWebTest`'s `@Import`. |
| analysis/presentation/api/MeetingReviewResponseAssembler.kt | `A/analysis/presentation/api/` | None. |
| analysis/presentation/api/dto/AgentAddMeetingReviewItemRequest.kt | `A/analysis/presentation/api/dto/` | `ProposalKind` comes from `shared.domain`. |
| analysis/presentation/api/dto/AgentPatchMeetingReviewItemsRequest.kt | **`A/agentchat/presentation/api/dto/`** | Imports `AgentBatchItems`, which would make analysis → agentchat a backward edge (H1). |
| analysis/presentation/api/dto/NoteTidyStatusResponse.kt | `A/analysis/presentation/api/dto/` | None. |
| analysis/presentation/api/dto/PatchMeetingReviewItemRequest.kt | `A/analysis/presentation/api/dto/` | `FieldPatch` comes from `shared.application`. |
| common/application/FieldPatch.kt (`FieldPatch`, `Patched`) | **`C/shared/application/FieldPatch.kt`** | `common` takes no new files. Note, project, analysis and agentchat all use it. |
| common/application/email/SendEmailHandler.kt (`MailKind`, `EmailMessage`, `RenderedEmail`, `EmailContent`, `SendEmailHandler`) | **`C/shared/application/email/…`** (guess: subpackage name) | Replaces NEW's `C/workspace/application/SendInvitationEmailHandler.kt`. |
| workspace/infra/email/InvitationEmailProperties.kt → common/infra/email/EmailProperties.kt (rename) | modify or rename `A/workspace/infra/email/InvitationEmailProperties.kt`. Options: keep it in place, or `A/shared/infra/email/EmailProperties.kt` (guess: the package `shared.infra.email` in the api module is legal because packages can span modules, but there is no precedent). | Don't put it under `common`. Only api adapters read it, so it stays in api. |
| common/infra/email/LoggingEmailSender.kt (replaces LoggingInvitationEmailSender) | `A/workspace/infra/email/` or `A/shared/infra/email/` (same choice as the previous row) | Delete `A/workspace/infra/email/LoggingInvitationEmailSender.kt`. |
| common/infra/email/MailMetrics.kt | **`C/shared/infra/MailMetrics.kt`** | It is called from application code (`InvitationEmailConsumer`, `NoteResultMailConsumer`) and takes no domain type. In `common.infra` it would fail CommonOwnershipRuleTest (application → common.infra). |
| workspace/infra/email/SesInvitationEmailSender.kt → common/infra/email/SesEmailSender.kt | rename `A/workspace/infra/email/SesInvitationEmailSender.kt` → `SesEmailSender` (same package choice as above) | NEW's file matches base exactly (verified), so OLD's rename diff applies cleanly. The logger name changes (H9). |
| common/presentation/api/GlobalExceptionHandler.kt (mod: extract `errorTypeOf`, map 3 exceptions) | modify `A/common/presentation/api/GlobalExceptionHandler.kt` | **Conflicting edit.** NEW (APP-1047) reworded every log line to "요청 거절: …" and the mapping has 2 more branches than base (APP-939). Redo the extraction by hand on NEW. Don't apply OLD's hunk, which reintroduces "업무 예외 거절/매핑 실패". |
| common/presentation/api/response/AppErrorType.kt (mod) | modify `A/common/presentation/api/response/AppErrorType.kt` | Add `NOTE_RESULT_MAIL_RATE_LIMITED`, `AGENT_APPROVAL_INVALID`, `AGENT_SCOPE_DENIED`. |

### Main: diarization, note, notification

| OLD path | NEW location | Needs rework |
|---|---|---|
| diarization/presentation/api/InternalDiarizationAgentController.kt | **`A/agentchat/presentation/api/`** | H1. Services and DTOs are unchanged (verified). |
| note/application/NoteResultEmail.kt | `C/note/application/NoteResultEmail.kt` | Implements `shared…EmailMessage`. |
| note/application/NoteResultMailConsumer.kt | **`A/note/application/NoteResultMailConsumer.kt`** (api module) | It catches `AwsServiceException`/`SdkException` and core has no AWS SDK. Precedent: `A/workspace/application/InvitationEmailConsumer.kt`. Import `MailMetrics` from `shared.infra`. Repositories return domain models; after `recipient.markSent` it must keep `saveRecipients(listOf(recipient))`. |
| note/application/NoteResultMailDispatcher.kt | `C/note/application/` | The outbox API is unchanged (verified: `OutboxDispatcher`, `MessageProducer`, `OutboxEvent.of(eventType, aggregateId, groupKey, payload, now)`). |
| note/application/NoteResultMailRepository.kt | `C/note/application/` | Signatures use the domain models. |
| note/application/PatchNoteAgendaHandler.kt (logic pulled out of UpdateNoteAgendaService) | `C/note/application/` | **`revise` must call `agendas.save(agenda)` and build the result from the saved instance.** NEW's `UpdateNoteAgendaService` already does this; `NoteAgendaResult.from` now `requireNotNull(createdAt)`. |
| note/application/PatchNoteHandler.kt (logic pulled out of UpdateNoteService) | `C/note/application/` | **`rename` must `noteRepository.save(note)` and use `saved`.** `NoteResult.from` requires a non-null `createdAt/updatedAt`. The project is now `ProjectView` (via `NoteAccessHandler.NoteWithProject`). |
| note/application/SendNoteResultMailService.kt | `C/note/application/` | Rate-limit props come from `shared.infra`. `requireNoteWithProject(...).project` is a `ProjectView` (has `workspaceId`). `mail.id` must be read from the **returned** saved model. |
| note/application/UpdateNoteAgendaService.kt (mod) | modify `C/note/application/UpdateNoteAgendaService.kt` | Merge with NEW's explicit save. |
| note/application/UpdateNoteService.kt (mod) | modify `C/note/application/UpdateNoteService.kt` | NEW added a `noteRepository` ctor param and a save. After the refactor the service only delegates to `PatchNoteHandler.rename` (which saves). |
| note/application/dto/PatchNoteAgendaCommand.kt, PatchNoteCommand.kt, SendNoteResultMailCommand.kt | `C/note/application/dto/` | `FieldPatch` comes from shared. |
| note/application/exception/NoteResultMailRateLimitedException.kt | `C/note/application/exception/` | `shared.domain.BaseException` plus a handler mapping. |
| note/domain/NoteOutboxEvent.kt (mod) | modify `C/note/domain/NoteOutboxEvent.kt` | Add one enum value. |
| note/domain/NoteResultMail.kt (`@Entity`) | **split**: `C/note/domain/NoteResultMail.kt` (`id: String?`, `createdAt: Instant?`, `create`/`restore`, invariants, `MAX_*` consts) + `P/note/infra/persistence/NoteResultMailEntity.kt` | Import `singleLine` from `shared.domain`. `AuditableEntity` becomes `AuditableJpaEntity` on the entity side. Append-only, so no `reflect`. |
| note/domain/NoteResultMailRecipient.kt (`@Entity`) | **split**: `C/note/domain/NoteResultMailRecipient.kt` + `P/note/infra/persistence/NoteResultMailRecipientEntity.kt` | `sentAt` is mutable, so the entity needs `reflect(model)` for `sentAt`. |
| note/infra/NoteResultMailRateLimitProperties.kt | **`C/shared/infra/NoteResultMailRateLimitProperties.kt`** | Read by a core service. Precedent: `InvitationRateLimitProperties`. |
| note/infra/email/NoteResultEmailContent.kt | `A/note/infra/email/NoteResultEmailContent.kt` | Thymeleaf is only in api. Import `singleLine` from `shared.domain`. |
| note/infra/persistence/NoteResultMailJpaRepository.kt (2 interfaces) | `P/note/infra/persistence/` | Typed on `*Entity`. The derived query `countByRequestedByAndCreatedAtGreaterThanEqual` works if the audit property is still `createdAt` on `AuditableJpaEntity` (guess, likely). |
| note/infra/persistence/NoteResultMailRepositoryImpl.kt | `P/note/infra/persistence/` | Map with `from`/`toDomain`/`reflect`. |
| note/presentation/api/InternalNoteAgentController.kt | **`A/agentchat/presentation/api/`** | H1. Services are unchanged (verified). |
| note/presentation/api/InternalNoteResultMailController.kt | **`A/agentchat/presentation/api/`** | H1. |
| note/presentation/api/dto/InternalNoteParticipantResponses.kt, InternalNoteResponse.kt, NoteResultMailResponse.kt, PatchNoteAgendaRequest.kt, PatchNoteRequest.kt, SendNoteResultMailRequest.kt | `A/note/presentation/api/dto/` | They don't import agentchat. `NoteResult`/`NoteParticipantInfo` are unchanged apart from `ProjectView` (verified). |
| notification/presentation/api/InternalNotificationAgentController.kt | **`A/agentchat/presentation/api/`** | H1. `MarkNotificationReadResponse` is in `A/notification/presentation/api/dto/NotificationResponse.kt` (verified). |

### Main: project, proposal, workspace

| OLD path | NEW location | Needs rework |
|---|---|---|
| project/application/CreateProjectTaskService.kt (mod) | modify `C/project/application/CreateProjectTaskService.kt` | NEW added `projects.save(project)` and moved `ProjectNotFoundException` to `shared.application.exception`. Change `byMember` → `ProjectTaskRevision.by(command.changeSource, …)`. |
| project/application/GetAgentTasksService.kt | `C/project/application/` | `ProjectNotFoundException` comes from `shared.application.exception`. `KnowledgeTaskStatus` comes from **`shared.domain`**. `projects.findByIdAndWorkspaceId` exists. Overlaps with NEW's `WorkspaceTaskFilter` (H7). |
| project/application/PatchProjectTaskHandler.kt (logic pulled out of UpdateProjectTaskService) | `C/project/application/` | **Re-extract from NEW's `UpdateProjectTaskService`**, which now has `knowledge.saveTask(task)` and `projects.save(project)` inside `if (changed)`. The `Project` domain model has `name` and `approvalVersion`. project → analysis (AssigneeHandler) points forward. |
| project/application/ProjectTaskQueryDao.kt (mod: `filteredTasks`) | modify `C/project/application/ProjectTaskQueryDao.kt` | NEW replaced `workspaceTasks()` with `workspaceTaskPage(workspaceId, WorkspaceTaskFilter, limit, after)` (APP-1043). Add `filteredTasks` next to it. |
| project/application/UpdateProjectTaskService.kt (mod → delegate) | modify `C/project/application/UpdateProjectTaskService.kt` | Delegate. Keep NEW's saves inside the handler. |
| project/application/dto/CreateProjectTaskCommand.kt, UpdateProjectTaskCommand.kt (mod: `changeSource`) | modify `C/project/application/dto/…` | `Assignee` stays in `analysis.domain`. |
| project/application/dto/PatchProjectTaskCommand.kt, ProjectTaskFilter.kt | `C/project/application/dto/` | `KnowledgeTaskStatus` comes from `shared.domain`. `FieldPatch` comes from shared. |
| project/domain/ProjectTaskChangeSource.kt | `C/project/domain/` | None. |
| project/domain/ProjectTaskRevision.kt (mod: `change_source` + `by`/`byAgent`) | modify `C/project/domain/ProjectTaskRevision.kt` **and** `P/project/infra/persistence/ProjectTaskRevisionEntity.kt` | Domain: add `changeSource: ProjectTaskChangeSource` (null on old rows means MEMBER; keep a nullable stored value or default it in `restore`). Add `byAgent`/`by` and extend `restore`. Entity: `@Enumerated @Column(name="change_source", length=16, updatable=false)` plus `from`/`toDomain`. No `reflect` (append-only). |
| project/infra/persistence/ProjectTaskQueryDaoImpl.kt (mod) | modify `P/project/infra/persistence/ProjectTaskQueryDaoImpl.kt` | Q paths are now `QProjectTaskEntity`/`QProjectEntity` aliases (`task`, `project`); `tasksWhere(vararg …)` still exists (verified). Check that `task.assignee.type/id` resolve on `AssigneeEmbeddable` (guess: same names). `AssigneeType` stays in analysis.domain. |
| project/presentation/api/InternalProjectAgentController.kt | **`A/agentchat/presentation/api/`** | H1. Signature drift: `GetWorkspaceTasksService` returns `WorkspaceTaskPage`, so read `.tasks` (§3). |
| project/presentation/api/dto/AgentProjectTasksRequests.kt | **`A/agentchat/presentation/api/dto/`** | Imports `AgentBatchItems` (H1). |
| project/presentation/api/dto/PatchProjectTaskRequest.kt | `A/project/presentation/api/dto/` | `KnowledgeTaskStatus` comes from `shared.domain`. `UpdateProjectTaskRequest.TaskAssigneeRequest` is unchanged. |
| proposal/presentation/api/InternalProposalAgentController.kt | **`A/agentchat/presentation/api/`** | H1. Services and DTOs are unchanged. |
| workspace/application/InvitationEmail.kt (moved out of SendInvitationEmailHandler.kt; implements EmailMessage) | replace `C/workspace/application/SendInvitationEmailHandler.kt` with `C/workspace/application/InvitationEmail.kt` | Delete the `SendInvitationEmailHandler` interface. |
| workspace/application/InvitationEmailConsumer.kt (mod) | modify **`A/workspace/application/InvitationEmailConsumer.kt`** | NEW added `workspaceInvitationRepository.save(invitation)` after send. Keep it. Inject `SendEmailHandler` and `MailMetrics` (shared). |
| workspace/application/SendInvitationEmailHandler.kt (deleted) | delete `C/workspace/application/SendInvitationEmailHandler.kt` | Also check `CT/workspace/application/InvitationEmailDispatcherTest.kt` and other users: `grep SendInvitationEmailHandler`. |
| workspace/infra/email/InvitationEmailContent.kt (mod: implements EmailContent) | modify `A/workspace/infra/email/InvitationEmailContent.kt` | Only the import differs (`shared.domain.singleLine`). |
| workspace/infra/email/LoggingInvitationEmailSender.kt (deleted) | delete `A/workspace/infra/email/LoggingInvitationEmailSender.kt` | Replaced by `LoggingEmailSender`. |
| workspace/presentation/api/InternalWorkspaceAgentController.kt | **`A/agentchat/presentation/api/`** | H1. `GetWorkspaceGuestsService` returns `WorkspaceGuestListPage` (§3). |
| workspace/presentation/api/dto/InternalWorkspaceMemberResponse.kt | `A/workspace/presentation/api/dto/` | None. |

### Resources and migrations

| OLD path | NEW location | Needs rework |
|---|---|---|
| src/main/resources/application.yml (mod) | modify root `src/main/resources/application.yml` | Add `note-result-mail.rate-limit`, `agent-chat.turn-context.enabled`, `agent-chat.batch-write.max-items`. The api slice copies this file, so the validator's max-items comes from it. |
| db/migration/V20261006_2048__agent_chat_note_states.sql | `persistence/src/main/resources/db/migration/` | Version ordering (H4). |
| db/migration/V20261006_2101__agent_chat_approval_executions.sql | same folder | H4. |
| db/migration/V20261006_2112__agent_chat_approval_decision.sql | same folder | H4. |
| db/migration/V20261006_2113__task_revision_change_source.sql | same folder | H4. |
| db/migration/V20261006_2250__agent_chat_approval_request_hash.sql | same folder | H4. |
| db/migration/V20261006_2312__note_result_mails.sql | same folder | H4. |
| db/migration/V20261009_1636__agent_chat_messages_turn_index.sql | same folder | H4. NEW has no `agent_chat_messages(turn_id)` index (V34 only adds the column), so there is no clash. |
| templates/email/note-result.html | root `src/main/resources/templates/email/note-result.html` | Next to `invitation.html`. |

### Tests

| OLD path (root `src/test/kotlin/com/heymoa/…`) | NEW location | Needs rework |
|---|---|---|
| agentchat/application/AgentChatTurnContextIT.kt | `RT/agentchat/application/` | Fixture API (`liveTurn`). |
| agentchat/application/AgentScopeHandlerTest.kt | `CT/agentchat/application/` | Pure MockK. Message mocks now return domain `AgentChatMessage` (`restore`). |
| agentchat/application/DispatchAgentChatHandlerTest.kt (mod) | modify `RT/agentchat/application/DispatchAgentChatHandlerTest.kt` (legacy root location) | It mocks `AgentChatAiPort`. |
| agentchat/application/ScopeRefResolverTest.kt (mod) | modify `CT/agentchat/application/ScopeRefResolverTest.kt` | Stub `findProjectIdsOfNotes`. |
| agentchat/application/ToolApprovalResolutionHandlerIT.kt (mod) | modify `RT/agentchat/application/…IT.kt` | None. |
| agentchat/application/ToolApprovalResolutionHandlerTest.kt (mod) | modify `CT/agentchat/application/…Test.kt` | `claimForResolution(id, decision)`. |
| agentchat/presentation/api/AgentApiAspectApiTest.kt | `RT/agentchat/presentation/api/` | It needs `AgentApiFixtureController` on the same (root) test classpath. |
| agentchat/presentation/api/AgentApiCoverageTest.kt | `RT/agentchat/presentation/api/` | It scans the `com.heymoa` classpath and asserts the fixture controller is found, so it must sit with the fixture. It also finds the relocated controllers in the api jar. |
| agentchat/presentation/api/AgentApiFixtureController.kt | `RT/agentchat/presentation/api/` | Keep it out of `api` testFixtures. Otherwise the `AbstractWebTest` slice would scan it and need its deps (`ObjectProvider<AgentApprovalExecutionRepository>`). |
| agentchat/presentation/api/AgentWriteRunnerTest.kt | `AT/agentchat/presentation/api/` | It is a unit test whose target is in api. |
| agentcontext/application/GetInternalNoteContextServiceIT.kt (mod) | modify `RT/agentcontext/application/…IT.kt` | One line. |
| agentcontext/presentation/api/InternalAgentContextControllerDocsTest.kt (mod) | modify `AT/agentcontext/presentation/api/…DocsTest.kt` | Field `speakerAssigned`. |
| analysis/application/GetNoteTidyStatusServiceIT.kt | `RT/analysis/application/` | Fixtures. |
| analysis/presentation/api/InternalAnalysisAgentControllerApiTest.kt | `RT/agentchat/presentation/api/` (follows the controller's package) | Fixtures (`liveTurn(card=…)`, `toolApproval`). |
| analysis/presentation/api/InternalAnalysisAgentControllerDocsTest.kt | `AT/agentchat/presentation/api/` | Add its controller deps to `AbstractWebTest`. |
| analysis/presentation/api/MeetingReviewDocumentation.kt (mod) | modify `AT/analysis/presentation/api/MeetingReviewDocumentation.kt` | Check whether NEW changed it after base. |
| common/presentation/api/BaseExceptionMappingTest.kt (mod) | modify `RT/common/presentation/api/BaseExceptionMappingTest.kt` | The string anchors must match however you extract `errorTypeOf` in NEW's handler (H6). |
| diarization/presentation/api/InternalDiarizationAgentControllerDocsTest.kt | `AT/agentchat/presentation/api/` | None. |
| note/application/NoteResultMailConsumerIT.kt | `RT/note/application/` | None. |
| note/infra/email/NoteResultEmailContentTest.kt | `RT/note/infra/email/` (guess) | Precedent: `RT/workspace/infra/email/InvitationEmailContentTest.kt` stays in root, because the template is in root resources. |
| note/presentation/api/InternalNoteAgentControllerApiTest.kt | `RT/agentchat/presentation/api/` | It calls `GetNotesService(userId, projectId)`, which now returns a page (APP-1019): `.notes` (guess: field name). |
| note/presentation/api/InternalNoteAgentControllerDocsTest.kt | `AT/agentchat/presentation/api/` | None. |
| note/presentation/api/InternalNoteResultMailControllerApiTest.kt | `RT/agentchat/presentation/api/` | None. |
| note/presentation/api/InternalNoteResultMailControllerDocsTest.kt | `AT/agentchat/presentation/api/` | None. |
| notification/presentation/api/InternalNotificationAgentControllerDocsTest.kt | `AT/agentchat/presentation/api/` | None. |
| project/application/GetAgentTasksServiceIT.kt | `RT/project/application/` | None. |
| project/application/PatchProjectTaskHandlerIT.kt | `RT/project/application/` | None. |
| project/application/UpdateProjectTaskServiceIT.kt (mod) | modify `RT/project/application/…IT.kt` | None. |
| project/application/UpdateProjectTaskServiceTest.kt (mod) | modify `CT/project/application/…Test.kt` | MockK ctor changes (the service now takes only the handler). NEW tests may assert save counts. |
| project/infra/persistence/ProjectTaskQueryDaoIT.kt (mod) | modify `RT/project/infra/persistence/…IT.kt` | It calls the removed `workspaceTasks(ws)`; use `workspaceTaskPage(ws, WorkspaceTaskFilter(), null, null).tasks`. |
| project/presentation/api/InternalProjectAgentControllerApiTest.kt | `RT/agentchat/presentation/api/` | None. |
| project/presentation/api/InternalProjectAgentControllerDocsTest.kt | `AT/agentchat/presentation/api/` | Stubs for `GetWorkspaceTasksService` return `WorkspaceTaskPage`. |
| proposal/presentation/api/InternalProposalAgentControllerDocsTest.kt | `AT/agentchat/presentation/api/` | None. |
| support/AbstractIntegrationTest.kt (mod: KDoc only) | modify `RT/support/AbstractIntegrationTest.kt` | KDoc only. |
| support/RecordingInvitationEmailSender.kt (mod) | modify `RT/support/RecordingInvitationEmailSender.kt` | Implement `SendEmailHandler`. |
| support/docs/AbstractWebTest.kt (mod) | modify `AT/support/docs/AbstractWebTest.kt` | Add the mocks OLD added, `@EnableConfigurationProperties(AuthProperties, AgentBatchWriteProperties)`, and `@Import(MeetingReviewResponseAssembler)`. **Drop OLD's context line for `GetCurrentTranscriptionSessionService`** (removed by APP-1007). Imports may only use api-visible types. |
| support/docs/AgentReadDocumentation.kt, AgentWriteDocumentation.kt | `AT/support/docs/` | None. |
| support/docs/DocsFixtures.kt (mod: `AGENT_TURN_ID`, `AGENT_APPROVAL_ID`) | modify `CTF/support/docs/DocsFixtures.kt` | None. |
| support/docs/ExposedEnumContractTest.kt (mod) | modify `AT/support/docs/ExposedEnumContractTest.kt` | None. |
| support/fixture/Fixtures.kt (mod: `task(due)`, `foreignTask`, `liveTurn(card)`, `speakerLabelResolvedTo`, `toolApproval`) | modify `PTF/support/fixture/Fixtures.kt` | NEW Fixtures is built on `*Store` helpers and ports. NEW `liveTurn(message, scope: List<ScopeRef>)` still exists, so add a `card` overload rather than replacing it. `toolApproval` uses `ToolApprovalRepository.insertIfAbsent` and `claimForResolution(id, decision)`. `speakerLabelResolvedTo` uses `NoteParticipantRepository`/`SpeakerAssignmentRepository` with domain models; use the returned `participant.id`. Check `TranscriptSegment.create(...).apply { assignSpeaker }` against NEW (guess). |
| workspace/presentation/api/InternalWorkspaceAgentControllerApiTest.kt | `RT/agentchat/presentation/api/` | None. |
| workspace/presentation/api/InternalWorkspaceAgentControllerDocsTest.kt | `AT/agentchat/presentation/api/` | `GetWorkspaceGuestsService` stub returns a page. |

---

## 3. Signature drift (OLD base 84860654 → NEW e3029f2a) on things the feature calls or edits

### Paging and list APIs

| Class | OLD | NEW | Impact |
|---|---|---|---|
| `GetWorkspaceTasksService` (APP-1043) | `invoke(userId, workspaceId): List<ProjectTaskResult>` | `invoke(userId, workspaceId, filter: WorkspaceTaskFilter = …, limit: Int? = null, afterDue: LocalDate? = null, afterTaskId: String? = null): WorkspaceTaskPage` (`tasks`, `totalCount`, `counts`, `hasMore`, `nextCursor`) | `InternalProjectAgentController.getWorkspaceTasks` must use `.tasks`. Consider passing a `WorkspaceTaskFilter` instead of filtering after the fact (H7). |
| `ProjectTaskQueryDao` (APP-1043) | `workspaceTasks(workspaceId): List<ProjectTaskResult>` | removed; `workspaceTaskPage(workspaceId, filter, limit, after): WorkspaceTaskPage` | The OLD `ProjectTaskQueryDaoIT` addition and `filteredTasks` sit next to it. |
| `GetWorkspaceGuestsService` (APP-1032) | `invoke(workspaceId, userId): List<WorkspaceGuestProjection>` | `invoke(workspaceId, userId, limit: Int? = null, afterDisplayName: String? = null, afterGuestId: String? = null): WorkspaceGuestListPage` | With no limit it returns everything. The internal controller must do `WorkspaceGuestListResponse(page.guests.map(...))`, or `WorkspaceGuestListResponse.from(page)`, but that adds `totalCount/hasMore/next*` to the agent contract. Decide which shape the AI contract wants. |
| `WorkspaceGuestListResponse` | `(guests)` | `(guests, totalCount, hasMore, nextDisplayName, nextGuestId)` with `from(page)` | The constructor call in OLD will not compile. |
| `NoteQueryDao` (APP-1019) | `findAllByProjectId`/`findAllByWorkspaceId: List<NoteListProjection>` | `findPageByProjectId/WorkspaceId(id, limit?, after?): NoteListPage` | The feature main code doesn't use it. OLD `InternalNoteAgentControllerApiTest` calls `GetNotesService(userId, projectId)`, whose signature gained `limit/after` and a page return. |
| Agent chat list (APP-1020) | — | `GetAgentChatsService`/`AgentChatQueryDao` keyset | Not used by the feature. No impact. |

### Explicit-save drift (domain/entity split)

| Class | OLD | NEW | Impact |
|---|---|---|---|
| `UpdateNoteService` | ctor (noteAccessHandler, meetingStarterHandler, noteParticipantHandler, noteQueryDao); mutate and rely on dirty checking | ctor gains `noteRepository`; `val saved = noteRepository.save(note)` is used for the result | `PatchNoteHandler.rename` must save. |
| `UpdateNoteAgendaService` | `agenda.edit()` then `from(agenda)` | `val saved = agendas.save(agenda)` then `from(saved)` | `PatchNoteAgendaHandler.revise` must save. |
| `NoteAgendaResult.from` / `NoteResult.from` | uses `createdAt`/`updatedAt` directly | `requireNotNull(createdAt/updatedAt)`, and `NoteResult.from(note, project: ProjectView, …)` | Always pass the saved instance. |
| `NoteAccessHandler` | `requireProjectMember(): Project`, `NoteWithProject(note, project: Project)` | returns `ProjectView(id, workspaceId, name, approvalVersion)` via the `ProjectReader` port | `SendNoteResultMailService` reads `.project.workspaceId` (fine). `PatchNoteHandler` destructures `NoteWithProject` (fine). |
| `AddMeetingReviewItemService` | ctor (access, segments, assignees, lifecycle: `MeetingReviewLifecycleLog`, requests, summaries) | the same plus `reviews: MeetingReviewRepository`; `lifecycle: MeetingReviewLifecycle` (port in `shared.application`); `MeetingReviewSnapshot.of(reviews.save(review))` | Handler extraction must keep the save and the port. |
| `UpdateMeetingReviewItemService` | ctor (access, assignees, suggestions, lifecycle Log) | adds `reviews`, uses the `MeetingReviewLifecycle` port, `shared.application.reject`, and `reviews.save(review)` before the snapshot | Same as above. |
| `UpdateProjectTaskService` | no explicit save | `knowledge.saveTask(task)` and `projects.save(project)` inside `if (changed)` | `PatchProjectTaskHandler.revise` must include both. |
| `CreateProjectTaskService` | — | `projects.save(project)` after `advanceApproval()` | Keep it when adding `changeSource`. |
| `InvitationEmailConsumer` (now in api) | — | `workspaceInvitationRepository.save(invitation)` after send | Keep it when switching to `SendEmailHandler` and `MailMetrics`. |
| `AgentChatTurnCreationHandler.create` | — | `agentChatRepository.save(chat)` before `touch` | Keep it. |

### Agent chat port and persistence drift

| Class | OLD | NEW | Impact |
|---|---|---|---|
| `DispatchAgentChatHandler` | `agentChatAiClient: AgentChatAiClient` (infra) | `agentChatAiClient: AgentChatAiPort` (application) | Re-apply OLD's hunk on NEW. |
| `AgentChatMessageApiRequest`, `ResumeApprovalApiRequest` | `agentchat.infra.ai.dto` | `agentchat.application.dto` (core) | Edit the moved files. |
| `ToolApproval` | `@Entity`, `var status` with `protected set`, ctor fields | pure model with `create(...)`/`restore(...)`, `var status` with `private set`, `createdAt`/`updatedAt` vals; entity `ToolApprovalEntity` | Add `decision`/`requestHash` to `restore` and `toDomain`. |
| `ToolApprovalJpaRepository` | JPQL `update ToolApproval a …` | `update ToolApprovalEntity a …`; `findFirstByTurnIdAndStatusOrderByCreatedAtDesc` returns an entity | Rewrite the OLD hunks against the entity name. |
| `AgentChatMessage` | `@Entity`, `createUser(chatId, turnId, content, scope)` | pure model, same `createUser` signature, `restore(...)`; entity `AgentChatMessageEntity` with JSONB `scope`/`refs` | Add `noteStates` in 4 places (ctor, `createUser`, `restore`, entity). |
| `ProjectTaskRevision` | `@Entity`, `byApproval`/`byMember`/`capture` | pure model with `id: String?` and `createdAt`; `byApproval`/`byMember`/`restore`; entity `ProjectTaskRevisionEntity` | Add `changeSource` plus `by`/`byAgent`. |
| `ScopeQueryDaoImpl` | `QNote.note`, `QProject.project` | `QNoteEntity.noteEntity`, `QProjectEntity.projectEntity as project` | Adjust the new query. |

### Classes that moved packages (imports to rewrite)

| Class | OLD package | NEW package |
|---|---|---|
| `BaseException`, `RetryLater`, `singleLine` | `common.domain` | `shared.domain` |
| `reject` | `common.application` | `shared.application` |
| `AuditableEntity` | `common.infra.persistence` | `AuditableJpaEntity` (persistence only) |
| `MeetingAnalysisFlowStatus`, `MeetingAnalysisRegion`, `ProposalKind`, `KnowledgeTaskStatus`, `ToolProvider`, `TranscriptionSession*` enums | `analysis.domain`, `proposal.domain`, `project.domain`, `integration.domain`, `transcription.domain` | `shared.domain` |
| `MeetingAnalysisFlow` | `analysis.application.dto` | `shared.application.dto` |
| `ProjectNotFoundException`, `MeetingAlreadyEndedException` | `project.application.exception` / `analysis.application.exception` | `shared.application.exception` |
| `ParticipantNotInNoteException` | `diarization.application.exception` | `note.application.exception` |
| `AgentChatMetrics`, `AgentChatTurnMetrics` | `agentchat.infra` | `agentchat.application` |
| `AuthProperties`, `IntegrationProperties` | — | `shared.infra` |
| `MeetingReviewLifecycleLog` | analysis.infra class | the `shared.application.MeetingReviewLifecycle` port |

### Unchanged, or one-import changes only (verified)

- No change: `AssigneeHandler`, `GetMeetingReviewService`, `GetProposalsService`/`GetProposalRevisionsService`, `AssignNoteSpeaker(s)Service`, `MarkNotificationReadService`, `GetWorkspaceMembersService`, `GetProjectsService`, `ToolApprovalResolutionHandler`, `ClaimedApproval`, `ScopeQueryDao`, `GetNoteService`, `GetNoteAgendasService`, `CreateNoteService`, `CreateNoteAgendaService`, `DeleteNoteAgendaService`, `ReplaceNote(Guest)ParticipantsService`, `CreateNoteGuestParticipantService`, `NoteParticipantHandler`, `MeetingStarterHandler`, `NoteAgendaEditHandler`.
- One import changed: `GetMeetingReviewSummaryService`, `GetMeetingAnalysisFlowService`, `GetProjectService`, `GetProjectTasksService`, `GetProjectTaskRevisionsService`.
- Presentation DTOs reused by the feature are identical: `ProposalsResponse`, `ProposalRevisionHistoryResponse`, `SpeakerListResponse`, `SegmentSpeakerResponse`, `Assign*Request`, `MeetingAnalysisFlowResponse`, `MeetingReviewSummaryResponse`, `MeetingReviewResponse`, `AddMeetingReviewItemRequest`, `NoteAgendaResponse`, `NoteRequest`, `NoteParticipantsRequest`, `NoteGuestParticipantRequest`, `WorkspaceGuestResponse`, `ProjectTaskListResponse`, `ProjectListResponse`, `ProjectResponse`, `CreateProjectTaskRequest`. `ProjectTaskResponse` and `UpdateProjectTaskRequest` changed only the `KnowledgeTaskStatus` import.

### Removed endpoints (APP-1007)

- `GetCurrentTranscriptionSessionService` and its endpoint are gone. The feature doesn't use it.
- It appears only as context in OLD's `AbstractWebTest` diff, so don't re-add it.
- No `/internal/v1` path in the feature collides with NEW's existing internal routes (checked the mapping list).

---

## 4. Hazards (cannot port 1:1)

### H1: backward imports from per-domain internal controllers

- In OLD, `note`/`project`/`analysis`/`diarization`/`notification`/`proposal`/`workspace` presentation files import `agentchat.*`. In `LAYER_ORDER` all of those domains sit below `agentchat`.
- `backward-imports.txt` is empty and shrink-only, so `BoundaryRuleTest` fails on about 9 files and roughly 50 import lines.
- Fix:
  - Put the 8 `Internal*AgentController`s and the 2 batch DTOs in `com.heymoa.agentchat.presentation.api(.dto)`.
  - Or push the contract types to `shared`; that is heavier and not recommended.
- It also makes `InternalProjectAgentController → AgentScopeHandler/AgentWriteRunner` legal.

### H2: presentation→infra and application→infra layering (`ModuleBoundaryRuleTest`)

- These OLD placements fail:
  - `AgentApiAspect` imports `agentchat.infra.AgentApiMetrics`.
  - `AgentBatchItems` imports `agentchat.infra.AgentBatchWriteProperties`.
  - `DispatchAgentChatHandler` imports `agentchat.infra.AgentChatTurnContextProperties`.
  - `SendNoteResultMailService` imports `note.infra.NoteResultMailRateLimitProperties`.
  - `NoteResultMailConsumer` imports `common.infra.email.MailMetrics`; this also fails `CommonOwnershipRuleTest`.
- New homes:
  - The metrics class goes to `agentchat.application`.
  - All `*Properties` and `MailMetrics` go to `C/shared/infra`.

### H3: entities inside core

- These OLD JPA entities must each be split into a core model plus a `persistence` `*Entity`: `AgentApprovalExecution` (+ `@Embeddable` id), `NoteResultMail`, `NoteResultMailRecipient`.
- These existing aggregates already split in NEW: `ToolApproval`, `AgentChatMessage`, `ProjectTaskRevision`.
- Watch for:
  - The model id is null before save, so read `mail.id` from `save()`'s return.
  - Recipient `sentAt` needs `reflect`.
  - Columns written by conditional UPDATE (`decision`, `request_hash`) must not be overwritten by `save`/`reflect`.
  - All JPQL and Q-types use `*Entity` names.

### H4: migration versions vs NEW's latest

- The six OLD files `V20261006_2048…2312` sort **before** NEW's `V20261007_1658` and `V20261009_1355`. `V20261009_1636` sorts after.
- `out-of-order: true` will apply them, and they touch different tables and columns, so there is no semantic conflict (verified).
- Rule `data-migration`: never renumber a version already applied to *any* DB.
  - If the OLD branch's migrations ran on a shared dev, local, or teammate DB, keep the names.
  - If they never left the feature worktree, re-stamp them at port time (`date +V%Y%m%d_%H%M__`) so the history reads in order.
  - **Decision needed.**
- They must live in `persistence/src/main/resources/db/migration/`; the old root path is forbidden.

### H5: dirty checking is gone

- Every OLD code path that relied on mutating a managed entity must now call `save`. List:
  - `PatchNoteHandler.rename`
  - `PatchNoteAgendaHandler.revise`
  - `PatchProjectTaskHandler.revise` (task and project)
  - `Add`/`PatchMeetingReviewItemHandler` (review)
  - `NoteResultMailConsumer` (recipient)
  - `AgentChatTurnCreationHandler` (chat)
- Batch: `BatchPatchMeetingReviewItemsService` patches several items on **one** locked `MeetingReview` instance.
  - Each `revise` saves and returns a fresh snapshot. Keep mutating and saving that same instance; never hold two copies (rule: "같은 행의 모델을 한 트랜잭션에서 둘 들고 둘 다 저장하지 않습니다").
  - Verify that `revision` on the returned snapshot matches the in-memory one (guess: yes, the domain computes it).
- Agent per-item batches (`AgentWriteRunner.each`) run `REQUIRES_NEW` per item inside a rolled-back outer transaction. Explicit saves inside the item transaction work the same. Verify with `PatchProjectTaskHandlerIT` and `InternalProjectAgentControllerApiTest`.

### H6: `GlobalExceptionHandler` conflict

- OLD rewrote the handler: it extracted `fun errorTypeOf(e)` and changed the log wording. NEW (APP-1047, APP-939) rewrote the same region: "요청 거절" wording and two new branches.
- Port by hand: move NEW's `when` into a public `errorTypeOf(e: BaseException): AppErrorType` and keep NEW's log lines. Then update the string anchors in `BaseExceptionMappingTest`. OLD changed them to `"fun errorTypeOf(e: BaseException): AppErrorType = when (e) {"` … `"else -> AppErrorType.INTERNAL_SERVER_ERROR"`.
- Add the 3 new exceptions (`AgentApprovalInvalidException`, `AgentScopeDeniedException`, `NoteResultMailRateLimitedException`). The handler's domain imports are allowed because it is api-owned and `common/presentation` is exempt from `BoundaryRuleTest`.

### H7: task search overlaps APP-1043

- NEW added `WorkspaceTaskFilter(status, assigneeUserId, projectId)` and `workspaceTaskPage`.
  - Its `assigneeUserId` **includes meeting-label assignees that resolve to that user** ("내 할 일" rule).
- OLD's `ProjectTaskFilter.assigneeUserId` matches only stored `USER` assignees, and adds `unassigned`, `dueBefore`, `dueMissing`.
- Porting OLD as-is gives two task filters with different "assignee = me" semantics. Options:
  - Extend `WorkspaceTaskFilter` and `workspaceTaskPage`.
  - Or keep `filteredTasks` and document the difference.
- **Decision needed.** Agent `assignee=me` would otherwise miss label-resolved tasks that the UI shows.

### H8: the email refactor touches files that moved

- The SES sender, logging sender, properties and content files moved to the api module. `SendInvitationEmailHandler` (the port) is in core. `InvitationEmailConsumer` is in api and now saves explicitly.
- `common/**` takes no new files, so the generic email types need a home:
  - Core contracts go in `shared.application.email`.
  - api adapters stay in `workspace.infra.email`, or go to `shared.infra.email` in the api module.
  - **Decision needed.**
- Also update `RT/support/RecordingInvitationEmailSender.kt`. Check other users of `SendInvitationEmailHandler` in NEW (e.g. `InvitationEmailAcceptanceTest`, `InvitationEmailConsumerIT`).

### H9: logger and scope_name changes

- These renames change the logger name and messages:
  - `SesInvitationEmailSender` → `SesEmailSender` ("초대 이메일 발송 시작/완료" becomes "이메일 발송 시작/완료").
  - `LoggingInvitationEmailSender` → `LoggingEmailSender`.
- These aren't in the logging rule's dashboard-dependency table, but rule `logging` asks you to check Grafana before renaming. Mention it in the PR Impact section.

### H10: AOP wiring

- api has no aspectj dependency. Add `spring-boot-starter-aspectj` to `api/build.gradle.kts`; it works today only through root and JPA transitive dependencies.
- The `@WebMvcTest` slice won't load `@Aspect @Component`; that was already true in OLD. So DocsTests document controllers without the guard, and the guard is covered by `AgentApiAspectApiTest` in root.

### H11: `AbstractWebTest` slice

- The relocated controllers' deps must all be mocked in the single `@MockkBean(types=…)` list.
- `AgentBatchItemsValidator` needs `AgentBatchWriteProperties` bound. OLD used `@EnableConfigurationProperties`; `ApiSliceApplication` also has `@ConfigurationPropertiesScan` (guess: the explicit annotation is still needed, as with `AuthProperties`).
- The api test sources must not import `persistence` or `realtime` types.

### H12: Fixtures

- NEW `Fixtures` has its own `liveTurn(message, scope: List<ScopeRef>)` and a different store-based constructor. Merge OLD's helpers (`foreignTask`, `speakerLabelResolvedTo`, `toolApproval`, `task(due)`, `liveTurn(card)`) into it rather than copying OLD's file.

### H13: contract and docs

- OLD added about 30 `/internal/v1/**` operations. Moving the controllers to the `agentchat` package doesn't change paths. operationIds come from DocsTest identifiers, so keep those identical to avoid AI-contract churn.
- Run `./gradlew clean openapi3`, then mirror to the docs repo per skill `pr-flow` (rule `api-contract`).
- `WorkspaceGuestListResponse` and the task list shape now carry paging fields (§3). Decide what the internal mirror returns.

---

## 5. Suggested work order (each chunk builds with `./gradlew spotlessCheck build` on its own)

1. **Shared primitives + config + migrations** (no behaviour change)
   - `C/shared/application/FieldPatch.kt`
   - The 3 properties in `C/shared/infra` (`AgentBatchWriteProperties`, `AgentChatTurnContextProperties`, `NoteResultMailRateLimitProperties`)
   - The 7 migrations in `persistence/…/db/migration`; settle the H4 naming first
   - `application.yml` keys
   - `aspectj` dependency in `api/build.gradle.kts`
2. **Turn context / note states (APP-938 part 1)**
   - Depends on chunk 1.
   - Code: `NoteState`; `AgentChatMessage` plus entity `noteStates`; `AgentChatTurnCreationHandler`; `ToolApproval` domain and entity `decision`; `claimForResolution(id, decision)` across repo, JPA and impl; `ToolApprovalResolutionHandler`; `ResolveToolApprovalService`; `ClaimedApproval`; `DispatchAgentChatHandler`; API request DTOs.
   - Tests: `ToolApprovalResolutionHandlerTest`/`IT`, `DispatchAgentChatHandlerTest`, `AgentChatTurnContextIT`.
   - Independent of the guard. Ships behind `agent-chat.turn-context.enabled=false`.
3. **Domain refactors that pull shared logic into handlers**
   - Depends on chunk 1. Re-extract each handler from NEW's services so the explicit saves are kept (H5).
   - Note: `PatchNoteHandler`, `PatchNoteAgendaHandler`, `UpdateNote(Agenda)Service`.
   - Analysis: `Add`/`PatchMeetingReviewItemHandler`, `BatchPatchMeetingReviewItemsService`, `AssigneeHandler.shown`, `GetNoteTidyStatusService`, `MeetingReviewResponseAssembler` plus `MeetingReviewController`.
   - Project: `ProjectTaskChangeSource`, revision domain and entity, `PatchProjectTaskHandler`, `UpdateProjectTaskService`, `CreateProjectTaskService`, commands; `GetAgentTasksService` + `filteredTasks` (settle H7).
   - Agentcontext: `speakerAssigned`.
   - Tests: the `UpdateProjectTaskService` Test/IT, `PatchProjectTaskHandlerIT`, `GetAgentTasksServiceIT`, `ProjectTaskQueryDaoIT`, `GetNoteTidyStatusServiceIT`, `GetInternalNoteContextServiceIT`, `InternalAgentContextControllerDocsTest`. Run the existing MeetingReview and ProjectTask docs and API tests as a regression check.
4. **Email generalization + note result mails**
   - Depends on chunk 1. Settle H8 placement first.
   - Generalization: shared email contracts, `MailMetrics`, `Ses`/`LoggingEmailSender` and `EmailProperties` (api), `InvitationEmail`/`Consumer`/`Content`, `RecordingInvitationEmailSender`.
   - Note result mails: `NoteResultMail` and `Recipient` domain + entity + repositories, `SendNoteResultMailService`, dispatcher, consumer (api), content (api), template, `NoteOutboxEvent` value, rate-limit exception, `AppErrorType`, handler branch.
   - Tests: `NoteResultMailConsumerIT`, `NoteResultEmailContentTest`; run the existing invitation email IT and acceptance tests.
5. **Agent guard core (APP-927 + card scope)**
   - Depends on chunks 1 and 2 (`bindRequest` and `approvedForWrite` sit on top of the `decision` column).
   - Core: `AgentScopeTarget`, `AgentWriteOperation`, `AgentWriteTargetKind`; `ScopeQueryDao.findProjectIdsOfNotes` plus impl; `AgentScopeHandler`; `AgentApiAccessHandler`; `ToolApproval.requestHash` + `bindRequest`; `AgentApprovalExecution` domain, entity, repo and handler; the 2 exceptions; `AgentApiMetrics`.
   - api: `GlobalExceptionHandler.errorTypeOf` (H6) and `AppErrorType`; `AgentApi` annotations, `AgentApiAspect`, `AgentWriteRunner`, `AgentWriteResponse`/batch DTOs/`AgentBatchItems`.
   - Tests: `AgentScopeHandlerTest` (CT), `AgentWriteRunnerTest` (AT), `ScopeRefResolverTest`; `AgentApiFixtureController`, `AgentApiAspectApiTest` and `AgentApiCoverageTest` (RT); `BaseExceptionMappingTest`.
6. **Internal read controllers**
   - Depends on chunks 3 and 5.
   - The `GET`-only internal endpoints in `A/agentchat/presentation/api/`: notes, agendas, meeting-review, summary, flow, tidy-status, proposals, projects, tasks, search, revisions, workspace members and guests (§3 page drift).
   - Plus DTOs, `AbstractWebTest` mocks, `AgentReadDocumentation`, `DocsFixtures`, and the read parts of the DocsTests and ApiTests.
7. **Internal write controllers + batch**
   - Depends on chunks 3, 4, 5 and 6.
   - Note, agenda and participant writes; review item create, patch and batch patch; task create, update and both per-item batches; speakers; notification read; result mail.
   - Plus `AgentWriteDocumentation`, the `ExposedEnumContractTest` pin, the remaining DocsTests and ApiTests, and the `Fixtures` helpers (`toolApproval`, `liveTurn(card)`, …).
8. **Contract and wrap-up**
   - Depends on chunk 7.
   - `./gradlew clean openapi3`; check the internal operations in `build/api-spec/openapi3.yml`; run the docs-repo mirror per `pr-flow`; run all 4 boundary tests and the full build.
