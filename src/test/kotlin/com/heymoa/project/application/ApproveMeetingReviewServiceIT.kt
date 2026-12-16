package com.heymoa.project.application

import com.heymoa.analysis.application.AddMeetingReviewItemService
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.application.MeetingReviewSuggestionHandler
import com.heymoa.analysis.application.RequestMeetingAnalysisHandler
import com.heymoa.analysis.application.UpdateMeetingReviewItemService
import com.heymoa.analysis.application.dto.DecisionChange
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.analysis.domain.ReviewDecision
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.analysis.domain.ReviewTaskChange
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.note.application.NoteRepository
import com.heymoa.outbox.infra.persistence.OutboxEventJpaRepository
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.project.application.dto.CreateProjectDecisionCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.project.domain.MeetingApproval
import com.heymoa.project.domain.ProjectAnalysisOutboxEvent
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.infra.persistence.MeetingApprovalJpaRepository
import com.heymoa.project.infra.persistence.ProjectTaskJpaRepository
import com.heymoa.project.infra.persistence.ProjectTaskRevisionJpaRepository
import com.heymoa.proposal.application.AppendRelationEventsService
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.ProposalViewerQueryDao
import com.heymoa.proposal.application.dto.AppendRelationEventsCommand
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventDraft
import com.heymoa.proposal.domain.RelationEventType
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.shared.application.dto.ProposalRevisionProjection
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.LocalDate

class ApproveMeetingReviewServiceIT(
    private val approve: ApproveMeetingReviewService,
    private val knowledge: ProjectKnowledgeRepository,
    private val knowledgeView: ProjectKnowledgeQueryDao,
    private val tasks: ProjectTaskJpaRepository,
    private val taskRevisions: ProjectTaskRevisionJpaRepository,
    private val approvals: MeetingApprovalJpaRepository,
    private val projects: ProjectRepository,
    private val reviews: MeetingReviewRepository,
    private val notes: NoteRepository,
    private val segments: TranscriptSegmentRepository,
    private val fixtures: Fixtures,
    private val apply: ApplyTranscriptAnalysisRunService,
    private val ledger: ProposalViewerQueryDao,
    private val add: AddMeetingReviewItemService,
    private val update: UpdateMeetingReviewItemService,
    private val transactionManager: PlatformTransactionManager,
    private val appendRelations: AppendRelationEventsService,
    private val analyses: MeetingAnalysisRequestRepository,
    private val members: WorkspaceMemberRepository,
    private val analysisRequests: RequestMeetingAnalysisHandler,
    private val diarizations: DiarizationJobRepository,
    private val suggestions: MeetingReviewSuggestionHandler,
    private val outbox: OutboxEventJpaRepository,
    private val createDecision: CreateProjectDecisionService,
    private val getDecision: GetProjectDecisionService,
    private val deleteNote: DeleteNoteService,
) : AbstractIntegrationTest() {
    private lateinit var f: MemberWithNote
    private lateinit var segmentIds: List<String>
    private lateinit var previous: MeetingApproval
    private lateinit var existing: KnowledgeReference
    private lateinit var other: KnowledgeReference
    private lateinit var previousRelation: KnowledgeRelation
    private lateinit var review: MeetingReview
    private lateinit var existingTask: ProjectTask
    private lateinit var action: MeetingReviewItem
    private lateinit var decision: MeetingReviewItem
    private lateinit var excluded: MeetingReviewItem

    @BeforeEach
    fun prepare() {
        f = fixtures.memberWithNote()
        val previousNote = fixtures.note(f.project, "이전 회의")
        previous = fixtures.meetingApproval(f, previousNote)
        val nodes = fixtures.approvedNodes(
            f,
            ProposalKind.DECISION to "기존 결정",
            ProposalKind.ISSUE to "기존 이슈",
            note = previousNote,
            approval = previous,
        )
        existing = nodes[0]
        other = nodes[1]
        existingTask = fixtures.task(
            f.projectId,
            "기존 업무",
            assignee = Assignee.user(f.userId),
            due = LocalDate.parse("2026-10-31"),
        )
        previousRelation = fixtures.knowledgeRelation(
            f.projectId,
            previous.id,
            KnowledgeEndpoint(KnowledgeEndpointKind.NODE, existing.itemId),
            KnowledgeEndpoint(KnowledgeEndpointKind.TASK, requireNotNull(existingTask.id)),
        )
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val session = fixtures.session(f.noteId)
        segmentIds = (1..2).map { n ->
            requireNotNull(
                segments.save(
                    TranscriptSegment.create(
                        requireNotNull(session.id),
                        f.noteId,
                        n.toLong(),
                        "발언 $n",
                        n * 100L,
                        n * 100L + 99,
                    ),
                ).id,
            )
        }
        apply(
            ApplyTranscriptAnalysisRunCommand(
                f.noteId,
                TSID.Factory.getTsid().toString(),
                1,
                2,
                listOf(
                    delta(ProposalKind.ACTION_ITEM, "새 업무", segmentIds[0]),
                    delta(ProposalKind.DECISION, "바뀐 결정", segmentIds[1]),
                    delta(ProposalKind.INSIGHT, "뺀 항목", segmentIds[1]),
                ),
                emptyList(),
            ),
        )
        val originals = ledger.findAllByNoteId(f.noteId).proposals.associateBy { it.content }
        action = item(originals.getValue("새 업무"), segmentIds[0], true, assignee = Assignee.user(f.userId))
        decision = item(originals.getValue("바뀐 결정"), segmentIds[1], true)
        excluded = item(originals.getValue("뺀 항목"), segmentIds[1], false)
        review = reviews.save(MeetingReview.create(f.noteId, listOf(action, decision, excluded)))
        fixtures.meetingAnalysis(
            f.note,
            f.userId,
            relationsResult = relationsResult(
                relation(action, decision, "PROPOSED", segmentIds[0]),
                relation(decision, excluded, "PROPOSED", segmentIds[1]),
                relation(decision, action, "UNCERTAIN", segmentIds[1]),
            ),
        )
    }

    @Test
    fun `미선택 결정과 할 일은 회의록에 남고 승인 결과와 프로젝트에서는 빠진다`() {
        val updated = update(
            f.userId,
            f.noteId,
            decision.itemId,
            UpdateMeetingReviewItemCommand(
                expectedReviewVersion = review.revision,
                expectedItemRevision = decision.revision,
                projectSelected = false,
            ),
        )
        val result = approve(command(updated.revision))
        assertThat(result.items.map { it.review.itemId }).containsExactly(action.itemId)
        assertThat(knowledge.findNode(f.projectId, decision.itemId)).isNull()
        val stored = requireNotNull(reviews.findByNoteId(f.noteId)).items.single { it.itemId == decision.itemId }
        assertThat(stored.included).isTrue()
        assertThat(stored.projectSelected).isFalse()
        assertThat(stored.edited).isFalse()
    }

    @Test
    fun `미선택 할 일은 확정해도 생성하지 않는다`() {
        val updated = update(
            f.userId,
            f.noteId,
            action.itemId,
            UpdateMeetingReviewItemCommand(
                expectedReviewVersion = review.revision,
                expectedItemRevision = action.revision,
                projectSelected = false,
            ),
        )
        val before = tasks.count()
        val result = approve(command(updated.revision))
        assertThat(result.items.map { it.review.itemId }).containsExactly(decision.itemId)
        assertThat(tasks.count()).isEqualTo(before)
        assertThat(
            requireNotNull(reviews.findByNoteId(f.noteId)).items.single {
                it.itemId == action.itemId
            }.included,
        ).isTrue()
    }

    @Test
    fun `회의 시작자가 아닌 멤버도 검토본을 확정한다`() {
        val peer = requireNotNull(fixtures.addMember(f.workspace).id)

        val result = approve(command().copy(requestedBy = peer))

        assertThat(result.items).isNotEmpty()
        assertThat(approvals.findByNoteId(f.noteId)?.id).isNotNull()
    }

    @Test
    fun `업무 변경 초안을 저장하고 선택을 바꿔도 실제 업무와 이력은 그대로이며 초안은 재조회된다`() {
        analyzeTaskChanges(action)
        val before = existingTask.values()
        val history = taskRevisions.count()
        val draft = taskDraft()
        val chosen = chooseTask(action, MeetingSuggestionDecision.APPLY, draft)
        val stored = requireNotNull(reviews.findByNoteId(f.noteId)).items.single { it.itemId == action.itemId }
        assertThat(stored.decisions).containsExactly(
            ReviewDecision(requireNotNull(existingTask.id), MeetingSuggestionDecision.APPLY, draft),
        )
        assertThat(stored.edited).isFalse()
        val kept = chooseTask(stored, MeetingSuggestionDecision.KEEP, revision = chosen.revision)
        assertThat(kept.items.single { it.itemId == action.itemId }.decisions.single().taskChange).isEqualTo(draft)
        val reapplied = chooseTask(
            kept.items.single { it.itemId == action.itemId },
            MeetingSuggestionDecision.APPLY,
            draft,
            kept.revision,
        )
        val cleared =
            chooseTask(reapplied.items.single { it.itemId == action.itemId }, null, revision = reapplied.revision)
        assertThat(cleared.items.single { it.itemId == action.itemId }.decisions).isEmpty()
        assertThat(requireNotNull(knowledge.findTask(f.projectId, requireNotNull(existingTask.id))).values())
            .isEqualTo(before)
        assertThat(taskRevisions.count()).isEqualTo(history)
    }

    @Test
    fun `확정은 기존 업무 변경과 새 업무 승격을 같은 승인으로 저장하고 재전송은 다시 적용하지 않는다`() {
        analyzeTaskChanges(action)
        val before = approvalVersion()
        val chosen = chooseTask(action, MeetingSuggestionDecision.APPLY, taskDraft())
        val request = command(chosen.revision)

        val result = approve(request)

        val changed = requireNotNull(knowledge.findTask(f.projectId, requireNotNull(existingTask.id)))
        assertThat(changed.values()).isEqualTo(
            ProjectTask.Values(existingTask.content, KnowledgeTaskStatus.COMPLETED, null, null),
        )
        assertThat(changed.revision).isEqualTo(existingTask.revision + 1)
        assertThat(result.approvalVersion).isEqualTo(before + 1)
        val recorded = taskRevisions.findAll().filter { it.approvalId == request.requestId }
        assertThat(recorded.map { it.taskId }).containsExactlyInAnyOrder(
            requireNotNull(existingTask.id),
            result.items.single { it.review.itemId == action.itemId }.approved.itemId,
        )
        assertThat(recorded.map { it.approvalVersion }).containsOnly(result.approvalVersion)
        assertThat(approve(request)).isEqualTo(result)
        assertThat(taskRevisions.findAll().filter { it.approvalId == request.requestId }).hasSize(2)
        assertThat(approvalVersion()).isEqualTo(before + 1)
    }

    @Test
    fun `미변경 초안 필드는 유지하고 사람이 편집한 담당과 기한을 확정한다`() {
        analyzeTaskChanges(action)
        val peer = requireNotNull(fixtures.addMember(f.workspace).id)
        val due = LocalDate.parse("2026-11-05")
        val chosen = chooseTask(
            action,
            MeetingSuggestionDecision.APPLY,
            ReviewTaskChange(
                existingTask.revision,
                assignee = ReviewTaskChange.AssigneeValue(Assignee.user(peer)),
                due = ReviewTaskChange.DueValue(due),
            ),
        )

        approve(command(chosen.revision))

        assertThat(requireNotNull(knowledge.findTask(f.projectId, requireNotNull(existingTask.id))).values())
            .isEqualTo(ProjectTask.Values(existingTask.content, existingTask.taskStatus, Assignee.user(peer), due))
    }

    @Test
    fun `업무가 다른 화면에서 바뀌면 승격과 승인 기록과 프로젝트 판이 모두 롤백된다`() {
        analyzeTaskChanges(action)
        val chosen = chooseTask(action, MeetingSuggestionDecision.APPLY, taskDraft())
        val concurrent = requireNotNull(knowledge.findTask(f.projectId, requireNotNull(existingTask.id)))
        concurrent.revise(concurrent.revision, concurrent.values().copy(content = "다른 화면에서 수정"))
        knowledge.saveTask(concurrent)
        val before = approvalVersion()
        val history = taskRevisions.count()

        assertThatThrownBy { approve(command(chosen.revision)) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)

        assertUnapproved(before, history)
        assertThat(tasks.findAll().map { it.content }).containsExactly("다른 화면에서 수정")
    }

    @Test
    fun `같은 업무를 여러 항목에서 반영하면 승인 전체를 거절한다`() {
        analyzeTaskChanges(action, decision)
        val first = chooseTask(action, MeetingSuggestionDecision.APPLY, taskDraft())
        val second = chooseTask(decision, MeetingSuggestionDecision.APPLY, taskDraft(), first.revision)
        val before = approvalVersion()
        val history = taskRevisions.count()

        assertThatThrownBy { approve(command(second.revision)) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)

        assertUnapproved(before, history)
        assertThat(tasks.findAll().map { it.content }).containsExactly(existingTask.content)
    }

    @Test
    fun `넘기기와 제외한 항목의 반영과 이미 적용한 옛 이력은 기존 업무를 바꾸지 않는다`() {
        analyzeTaskChanges(action, decision, excluded)
        val first = chooseTask(action, MeetingSuggestionDecision.KEEP, taskDraft())
        val second = chooseTask(decision, MeetingSuggestionDecision.APPLIED, revision = first.revision)
        val third = chooseTask(excluded, MeetingSuggestionDecision.APPLY, taskDraft(), second.revision)
        val history = taskRevisions.findAll().filter { it.taskId == existingTask.id }.size

        approve(command(third.revision))

        assertThat(requireNotNull(knowledge.findTask(f.projectId, requireNotNull(existingTask.id))).values())
            .isEqualTo(existingTask.values())
        assertThat(taskRevisions.findAll().filter { it.taskId == existingTask.id }).hasSize(history)
    }

    private fun assertUnapproved(version: Long, history: Long) {
        assertThat(approvedEvents()).isEmpty()
        assertThat(approvals.findByNoteId(f.noteId)).isNull()
        assertThat(reviews.findByNoteId(f.noteId)?.approvalId).isNull()
        assertThat(approvalVersion()).isEqualTo(version)
        assertThat(taskRevisions.count()).isEqualTo(history)
        assertThat(requireNotNull(knowledge.findNode(f.projectId, existing.itemId)).endedAt).isNull()
    }

    @Test
    fun `상태만 바꾸는 초안을 재조회해 확정하면 담당과 기한은 유지된다`() {
        analyzeTaskChanges(action)
        val draft = ReviewTaskChange(existingTask.revision, KnowledgeTaskStatus.CANCELLED)
        val chosen = chooseTask(action, MeetingSuggestionDecision.APPLY, draft)
        val stored = requireNotNull(reviews.findByNoteId(f.noteId)).items.single { it.itemId == action.itemId }
        assertThat(stored.decisions.single().taskChange).isEqualTo(draft)

        approve(command(chosen.revision))

        assertThat(requireNotNull(knowledge.findTask(f.projectId, requireNotNull(existingTask.id))).values())
            .isEqualTo(existingTask.values().copy(taskStatus = KnowledgeTaskStatus.CANCELLED))
    }

    @Test
    fun `초안 저장 뒤 담당이 워크스페이스를 떠나면 업무 변경과 승인을 롤백한다`() {
        analyzeTaskChanges(action)
        val peer = requireNotNull(fixtures.addMember(f.workspace).id)
        val chosen = chooseTask(
            action,
            MeetingSuggestionDecision.APPLY,
            ReviewTaskChange(
                existingTask.revision,
                assignee = ReviewTaskChange.AssigneeValue(Assignee.user(peer)),
            ),
        )
        members.delete(requireNotNull(members.findByWorkspaceIdAndUserId(f.workspaceId, peer)))
        val before = approvalVersion()
        val history = taskRevisions.count()

        assertThatThrownBy { approve(command(chosen.revision)) }
            .isInstanceOf(ProjectKnowledgeItemInvalidException::class.java)

        assertUnapproved(before, history)
        assertThat(requireNotNull(knowledge.findTask(f.projectId, requireNotNull(existingTask.id))).values())
            .isEqualTo(existingTask.values())
    }

    private fun taskDraft() = ReviewTaskChange(
        existingTask.revision,
        KnowledgeTaskStatus.COMPLETED,
        ReviewTaskChange.AssigneeValue(null),
        ReviewTaskChange.DueValue(null),
    )

    @Test
    fun `현재 담당과 같은 사람을 초안에 골랐어도 그 사람이 떠났으면 확정하지 않는다`() {
        analyzeTaskChanges(action)
        val peer = requireNotNull(fixtures.addMember(f.workspace).id)
        val chosen = chooseTask(
            action,
            MeetingSuggestionDecision.APPLY,
            ReviewTaskChange(
                existingTask.revision,
                KnowledgeTaskStatus.COMPLETED,
                ReviewTaskChange.AssigneeValue(existingTask.assignee),
            ),
        )
        members.delete(requireNotNull(members.findByWorkspaceIdAndUserId(f.workspaceId, f.userId)))
        val before = approvalVersion()
        val history = taskRevisions.count()

        assertThatThrownBy { approve(command(chosen.revision).copy(requestedBy = peer)) }
            .isInstanceOf(ProjectKnowledgeItemInvalidException::class.java)

        assertUnapproved(before, history)
        assertThat(requireNotNull(knowledge.findTask(f.projectId, requireNotNull(existingTask.id))).values())
            .isEqualTo(existingTask.values())
    }

    @Test
    fun `분석이 한 항목에서 같은 업무를 중복 제안해도 확정은 서버 오류 대신 충돌로 거절한다`() {
        analyzeTaskChanges(action, action)
        val chosen = chooseTask(action, MeetingSuggestionDecision.APPLY, taskDraft())
        val before = approvalVersion()
        val history = taskRevisions.count()

        assertThatThrownBy { approve(command(chosen.revision)) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)

        assertUnapproved(before, history)
    }

    @Test
    fun `관계 재분석이 대상 업무 판을 갱신해도 옛 초안 확정은 서버 오류 대신 충돌로 거절한다`() {
        analyzeTaskChanges(action)
        val chosen = chooseTask(action, MeetingSuggestionDecision.APPLY, taskDraft())
        existingTask.revise(existingTask.revision, existingTask.values().copy(content = "갱신된 업무"))
        existingTask = knowledge.saveTask(existingTask)
        analyzeTaskChanges(action)
        val before = approvalVersion()
        val history = taskRevisions.count()

        assertThatThrownBy { approve(command(chosen.revision)) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)

        assertUnapproved(before, history)
    }

    private fun analyzeTaskChanges(vararg sources: MeetingReviewItem) = fixtures.meetingAnalysis(
        f.note,
        f.userId,
        relationsResult = """{"contexts":[],"relations":[],"taskChanges":[${sources.joinToString(",") {
            """{"proposal":${reference(
                it,
            )},"target":{"type":"APPROVED","itemId":"${existingTask.id}","revision":${existingTask.revision}},"status":"COMPLETED","reason":"완료 확인","citations":[]}"""
        }}]}""",
    )

    private fun chooseTask(
        item: MeetingReviewItem,
        choice: MeetingSuggestionDecision?,
        draft: ReviewTaskChange? = null,
        revision: Long = review.revision,
    ) = update(
        f.userId,
        f.noteId,
        item.itemId,
        UpdateMeetingReviewItemCommand(
            revision,
            item.revision,
            decisions = listOf(DecisionChange(requireNotNull(existingTask.id), choice, draft)),
        ),
    )

    @Test
    fun `확정하면 할 일을 승격하고 END 로 저장한 옛 노드를 끝내며 분석 관계를 저장하고 같은 요청은 같은 결과로 수렴한다`() {
        val before = approvalVersion()
        analyzeWithReplacements(decision to existing)
        val chosen = choose(decision, existing, MeetingSuggestionDecision.END)
        val command = command(revision = chosen.revision)

        val result = approve(command)

        assertThat(result.approvalVersion).isEqualTo(before + 1)
        val taskRef = result.items.single { it.review.itemId == action.itemId }.approved
        assertThat(requireNotNull(knowledge.findTask(f.projectId, taskRef.itemId)).values())
            .isEqualTo(ProjectTask.Values("새 업무", KnowledgeTaskStatus.OPEN, Assignee.user(f.userId), null))
        assertThat(taskRevisions.findAll().filter { it.taskId == taskRef.itemId }.map { it.approvalId })
            .containsExactly(command.requestId)
        assertThat(result.items.map { it.review.itemId }).containsExactlyInAnyOrder(action.itemId, decision.itemId)
        assertThat(requireNotNull(knowledge.findNode(f.projectId, existing.itemId)).endedByApprovalId)
            .isEqualTo(command.requestId)
        assertThat(knowledgeView.relations(f.projectId).single { it.id == previousRelation.id }.current).isFalse()
        val stored = knowledgeView.relations(f.projectId).filter { it.id in result.relationIds && it.source == taskRef }
        assertThat(stored).singleElement().satisfies({
            assertThat(it.source).isEqualTo(taskRef)
            val chosenDecision = chosen.items.single { item -> item.itemId == decision.itemId }
            assertThat(it.target).isEqualTo(KnowledgeReference(decision.itemId, chosenDecision.revision))
            assertThat(it.evidence).containsExactly(segmentIds[0])
        })
        assertThat(reviews.findByNoteId(f.noteId)?.approvalId).isEqualTo(command.requestId)
        assertThat(approve(command)).isEqualTo(result)
        assertThat(approvalVersion()).isEqualTo(before + 1)
        val event = approvedEvents().single()
        assertThat(event.aggregateId).isEqualTo(f.projectId)
        assertThat(event.groupKey).isNull()
        assertThat(event.payload).containsEntry("projectId", f.projectId)
            .containsEntry("workspaceId", f.workspaceId)
            .containsEntry("noteId", f.noteId)
            .containsEntry("approvedBy", f.userId)
            .containsKey("approvedAt")
        assertThat((event.payload["approvalVersion"] as Number).toLong()).isEqualTo(result.approvalVersion)
    }

    @Test
    fun `사람이 직접 만든 결정도 END 로 고르면 승인이 끝내고 관계의 끝점이 된다`() {
        val made = createDecision(
            CreateProjectDecisionCommand(f.userId, f.workspaceId, f.projectId, "직접 만든 결정"),
        )
        val target = KnowledgeReference(made.decisionId, made.revision)
        analyzeWithReplacements(decision to target)
        val command = command(revision = choose(decision, target, MeetingSuggestionDecision.END).revision)

        val result = approve(command)

        val end = getDecision(f.userId, f.workspaceId, f.projectId, made.decisionId)
        assertThat(end.decision.current).isFalse()
        assertThat(end.decision.end?.note?.noteId).isEqualTo(f.noteId)
        assertThat(end.relations).singleElement().satisfies({
            assertThat(it.itemId).isEqualTo(decision.itemId)
            assertThat(it.outgoing).isFalse()
            assertThat(it.current).isFalse()
        })
        assertThat(knowledgeView.relations(f.projectId).map { it.id }).containsAll(result.relationIds)

        val admin = fixtures.user("관리자").also { fixtures.member(f.workspace, it, WorkspaceMemberRole.ADMIN) }
        deleteNote(requireNotNull(admin.id), f.noteId)
        val afterDeletion = getDecision(f.userId, f.workspaceId, f.projectId, made.decisionId).decision
        assertThat(afterDeletion.current).isFalse()
        assertThat(afterDeletion.end?.note).isNull()
    }

    private fun approvedEvents() =
        outbox.findAll().filter { it.eventType == ProjectAnalysisOutboxEvent.MEETING_REVIEW_APPROVED.name }

    @Test
    fun `제외된 항목의 END 와 KEEP 으로 고른 대상은 끝내지 않는다`() {
        analyzeWithReplacements(decision to existing, excluded to other)
        val kept = choose(decision, existing, MeetingSuggestionDecision.KEEP)
        val chosen = choose(excluded, other, MeetingSuggestionDecision.END, reviewVersion = kept.revision)

        approve(command(revision = chosen.revision))

        assertThat(requireNotNull(knowledge.findNode(f.projectId, existing.itemId)).endedAt).isNull()
        assertThat(requireNotNull(knowledge.findNode(f.projectId, other.itemId)).endedAt).isNull()
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `성공한 관계의 END 선택은 담당 요청과 재시도 뒤에도 확정에 반영한다`(automatic: Boolean) {
        diarizations.save(DiarizationJob.create(f.noteId).apply { conclude(DiarizationOutcome.SUCCEEDED) })
        val replacement = projectRelation(decision, existing, segmentIds[1])
        val result = """{"projectRelations":[$replacement],"taskChanges":[]}"""
        fixtures.meetingAnalysisV2(
            f.note,
            f.userId,
            listOf(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS),
            """{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"v",""" +
                """"result":{"headline":null,"decisions":[],"sections":[]}}""",
            """{"region":"RELATIONS","status":"SUCCEEDED","resultVersion":"v","result":$result}""",
        )
        val chosen = choose(decision, existing, MeetingSuggestionDecision.END)
        if (!automatic) {
            fixtures.meetingAnalysisV2(
                f.note,
                f.userId,
                listOf(MeetingAnalysisRegion.ITEM_ENRICHMENT),
                """{"region":"ITEM_ENRICHMENT","status":"FAILED","error":{"code":"MODEL","message":"x"}}""",
            )
        }

        val retryId = if (automatic) {
            requireNotNull(analysisRequests.requestEnrichment(f.noteId))
        } else {
            analysisRequests.requestNowRetryable(f.userId, f.noteId)
        }
        val command = command(revision = chosen.revision)
        approve(command)

        assertThat(analyses.findById(retryId)?.requestedRegions).containsExactly(MeetingAnalysisRegion.ITEM_ENRICHMENT)
        assertThat(requireNotNull(knowledge.findNode(f.projectId, existing.itemId)).endedByApprovalId)
            .isEqualTo(command.requestId)
        assertThat(reviews.findByNoteId(f.noteId)?.approvalId).isEqualTo(command.requestId)
    }

    @Test
    fun `다른 확정이 먼저 끝낸 노드에 END 가 저장돼 있어도 확정은 성공하고 처음 끝낸 확정을 유지한다`() {
        analyzeWithReplacements(decision to existing)
        val chosen = choose(decision, existing, MeetingSuggestionDecision.END)
        TransactionTemplate(transactionManager).executeWithoutResult {
            fixtures.endNode(f.projectId, existing.itemId, Instant.now(), previous.id)
        }

        val result = approve(command(revision = chosen.revision))

        assertThat(approvals.findByNoteId(f.noteId)?.id).isNotNull()
        assertThat(result.items).isNotEmpty()
        assertThat(requireNotNull(knowledge.findNode(f.projectId, existing.itemId)).endedByApprovalId)
            .isEqualTo(previous.id)
    }

    @Test
    fun `사라진 END 제안은 충돌로 거절하고 없는 노드는 불변식 위반으로 아무것도 쓰지 않는다`() {
        val notSuggested = saveEndDirectly(decision, existing.itemId)

        assertThatThrownBy {
            approve(command(revision = notSuggested))
        }.isInstanceOf(ProjectKnowledgeConflictException::class.java)

        val missing = KnowledgeReference(TSID.Factory.getTsid().toString(), 1)
        analyzeWithReplacements(decision to missing)
        val missingNode = saveEndDirectly(decision, missing.itemId)

        assertThatThrownBy { approve(command(revision = missingNode)) }.isInstanceOf(IllegalStateException::class.java)

        assertThat(approvals.findByNoteId(f.noteId)).isNull()
        assertThat(tasks.findAll().map { it.content }).containsExactly("기존 업무")
        assertThat(requireNotNull(knowledge.findNode(f.projectId, existing.itemId)).endedAt).isNull()
    }

    @Test
    fun `최신 분석 요청의 RELATIONS 가 성공하지 않았으면 확정하지 않는다`() {
        fixtures.meetingAnalysis(f.note, f.userId, relations = MeetingRegionStatus.FAILED)

        assertThatThrownBy { approve(command()) }.isInstanceOf(ProjectKnowledgeConflictException::class.java)

        assertThat(approvals.findByNoteId(f.noteId)).isNull()
        assertThat(reviews.findByNoteId(f.noteId)?.approvalId).isNull()
    }

    @Test
    fun `요약이 성공하고 RELATIONS 만 실패해도 검토 가능이라 프로젝트 대비 제안 없이 확정한다`() {
        fixtures.meetingAnalysis(
            f.note,
            f.userId,
            relations = MeetingRegionStatus.FAILED,
            summaryResult = """{"headline":null,"lead":[],"clusters":[],"paragraphs":[]}""",
        )

        val result = approve(command())

        assertThat(result.items.map { it.review.itemId }).containsExactlyInAnyOrder(action.itemId, decision.itemId)
        assertThat(result.relationIds).isEmpty()
    }

    @Test
    fun `이슈에 담당·기한을 두고 확정해도 할 일이 생기지 않고 내부 지식 조회의 그 노드에는 담당·기한이 없다`() {
        val added = add(
            f.userId,
            f.noteId,
            review.revision,
            ProposalKind.ISSUE,
            "남은 이슈",
            assignee = Assignee.user(f.userId),
            due = LocalDate.parse("2026-09-30"),
        )
        val issue = added.items.single { it.kind == ProposalKind.ISSUE }

        approve(command(revision = added.revision))

        assertThat(tasks.findAll().map { it.content }).containsExactlyInAnyOrder("기존 업무", "새 업무")
        assertThat(requireNotNull(knowledge.findNode(f.projectId, issue.itemId)).assignee)
            .isEqualTo(Assignee.user(f.userId))
        val node = knowledgeView.itemsByIds(f.projectId, listOf(issue.itemId)).single()
        assertThat(node.assignee).isNull()
        assertThat(node.due).isNull()
    }

    private fun approvalVersion() =
        requireNotNull(projects.findByIdAndWorkspaceId(f.projectId, f.workspaceId)).approvalVersion

    private fun command(revision: Long = review.revision) = ApproveMeetingReviewCommand(
        f.userId,
        f.noteId,
        TSID.Factory.getTsid().toString(),
        requireNotNull(review.id),
        revision,
        "확정 본문",
    )

    private fun analyzeWithReplacements(vararg replacements: Pair<MeetingReviewItem, KnowledgeReference>) =
        fixtures.meetingAnalysis(
            f.note,
            f.userId,
            relationsResult = relationsResult(
                relation(action, decision, "PROPOSED", segmentIds[0]),
                relation(decision, excluded, "PROPOSED", segmentIds[1]),
                relation(decision, action, "UNCERTAIN", segmentIds[1]),
                projectRelations = replacements.map { (source, target) ->
                    projectRelation(source, target, segmentIds[1])
                },
            ),
        )

    private fun saveEndDirectly(item: MeetingReviewItem, targetId: String): Long {
        val stored = requireNotNull(reviews.findByNoteId(f.noteId))
        val current = stored.items.single { it.itemId == item.itemId }
        val ended = current.copy(decisions = listOf(ReviewDecision(targetId, MeetingSuggestionDecision.END)))
        stored.replace(stored.revision, current.revision, ended)
        return reviews.save(stored).revision
    }

    private fun choose(
        item: MeetingReviewItem,
        target: KnowledgeReference,
        decision: MeetingSuggestionDecision,
        reviewVersion: Long = review.revision,
    ) = update(
        f.userId,
        f.noteId,
        item.itemId,
        UpdateMeetingReviewItemCommand(
            reviewVersion,
            item.revision,
            decisions = listOf(DecisionChange(target.itemId, decision)),
        ),
    )

    @Test
    fun `확정은 이번 회의 명제에서 프로젝트의 기존 노드로 가는 분석 관계를 저장하고 고르지 않은 대체는 끝내지 않는다`() {
        fixtures.meetingAnalysis(
            f.note,
            f.userId,
            relationsResult = """{"contexts":[],"relations":[],""" +
                """"projectRelations":[${projectRelation(decision, existing, segmentIds[1])}]}""",
        )

        val result = approve(command())

        val stored = knowledgeView.relations(f.projectId).filter { it.id in result.relationIds }
        assertThat(stored).singleElement().satisfies({
            assertThat(it.source).isEqualTo(KnowledgeReference(decision.itemId, decision.revision))
            assertThat(it.target).isEqualTo(existing)
            assertThat(it.evidence).containsExactly(segmentIds[1])
        })
        assertThat(requireNotNull(knowledge.findNode(f.projectId, existing.itemId)).endedAt).isNull()
    }

    @Test
    fun `원장 사건이 있으면 콜백 관계 대신 열린 원장 관계만 이유 · 근거 없이 저장하고 뺀 항목에 닿는 관계는 버린다`() {
        val (actionRef, decisionRef, excludedRef) = listOf(action, decision, excluded).map {
            requireNotNull(it.originalProposalRef)
        }
        appendRelations(
            AppendRelationEventsCommand(
                f.noteId,
                TSID.Factory.getTsid().toString(),
                listOf(
                    event(RelationEventType.ASSERTED, actionRef, decisionRef, "SUPPORTS"),
                    event(RelationEventType.ASSERTED, decisionRef, excludedRef, "SUPPORTS"),
                    event(RelationEventType.ASSERTED, decisionRef, actionRef, "CHALLENGES"),
                    event(RelationEventType.WITHDRAWN, decisionRef, actionRef, "CHALLENGES"),
                ),
            ),
        )

        val result = approve(command())

        val stored = knowledgeView.relations(f.projectId).filter { it.id in result.relationIds }
        val taskRef = result.items.single { it.review.itemId == action.itemId }.approved
        assertThat(stored).singleElement().satisfies({
            assertThat(it.source).isEqualTo(taskRef)
            assertThat(it.target.itemId).isEqualTo(decision.itemId)
            assertThat(it.kind).isEqualTo("SUPPORTS")
            assertThat(it.reason).isNull()
            assertThat(it.evidence).isEmpty()
        })
    }

    @Test
    fun `새 요약 주기에서는 이전 관계 제안을 조회하거나 새로 선택할 수 없다`() {
        analyzeWithReplacements(decision to existing)
        fixtures.meetingAnalysisV2(
            f.note,
            f.userId,
            listOf(MeetingAnalysisRegion.SUMMARY),
            """{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"v","result":{"sections":[]}}""",
        )

        assertThat(suggestions.suggestions(f.noteId, review.items)).isEmpty()
        assertThatThrownBy { choose(decision, existing, MeetingSuggestionDecision.END) }
            .isInstanceOf(MeetingReviewInvalidException::class.java)
    }

    @Test
    fun `새 주기에서 사라진 END 선택은 충돌 뒤 해제해서 확정한다`() {
        analyzeWithReplacements(decision to existing)
        val chosen = choose(decision, existing, MeetingSuggestionDecision.END)
        fixtures.meetingAnalysisV2(
            f.note,
            f.userId,
            listOf(MeetingAnalysisRegion.SUMMARY),
            """{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"v","result":{"sections":[]}}""",
        )

        assertThatThrownBy { approve(command(revision = chosen.revision)) }
            .isInstanceOf(ProjectKnowledgeConflictException::class.java)
        assertThat(approvals.findByNoteId(f.noteId)).isNull()
        val stored = chosen.items.single { it.itemId == decision.itemId }
        val cleared = update(
            f.userId,
            f.noteId,
            stored.itemId,
            UpdateMeetingReviewItemCommand(
                chosen.revision,
                stored.revision,
                decisions = listOf(DecisionChange(existing.itemId, null)),
            ),
        )
        val result = approve(command(revision = cleared.revision))

        assertThat(cleared.items.single { it.itemId == stored.itemId }.decisions).isEmpty()
        assertThat(result.relationIds).isEmpty()
        assertThat(requireNotNull(knowledge.findNode(f.projectId, existing.itemId)).endedAt).isNull()
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `화자 분리 뒤 관계 요청이 아직 없으면 요약만 끝나도 확정하지 않는다`(diarized: Boolean) {
        val job = DiarizationJob.create(f.noteId)
        if (diarized) job.conclude(DiarizationOutcome.SUCCEEDED)
        diarizations.save(job)
        fixtures.meetingAnalysisV2(
            f.note,
            f.userId,
            listOf(MeetingAnalysisRegion.SUMMARY),
            """{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"v","result":{"sections":[]}}""",
        )
        val beforeVersion = approvalVersion()

        assertThatThrownBy { approve(command()) }.isInstanceOf(ProjectKnowledgeConflictException::class.java)
        assertThat(approvals.findByNoteId(f.noteId)).isNull()
        assertThat(reviews.findByNoteId(f.noteId)?.approvalId).isNull()
        assertThat(approvalVersion()).isEqualTo(beforeVersion)
        assertThat(tasks.findAll().map { it.content }).containsExactly("기존 업무")
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `화자 분리가 없거나 실패하면 관계 요청 없이도 요약으로 확정한다`(failed: Boolean) {
        if (failed) diarizations.save(DiarizationJob.create(f.noteId).apply { conclude(DiarizationOutcome.FAILED) })
        fixtures.meetingAnalysisV2(
            f.note,
            f.userId,
            listOf(MeetingAnalysisRegion.SUMMARY),
            """{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"v","result":{"sections":[]}}""",
        )

        val result = approve(command())

        assertThat(result.items.map { it.review.itemId }).containsExactlyInAnyOrder(action.itemId, decision.itemId)
        assertThat(result.relationIds).isEmpty()
        assertThat(approvals.findByNoteId(f.noteId)?.id).isNotNull()
    }

    @Test
    fun `프로젝트 대비 재요청이 아직 답하지 않았으면 확정하지 않는다`() {
        val requestId = TSID.Factory.getTsid().toString()
        analyses.save(
            MeetingAnalysisRequest.create(
                requestId,
                f.noteId,
                f.userId,
                """{"schemaVersion":2,"requestId":"$requestId","requestedRegions":["RELATIONS"],""" +
                    """"inputs":{"noteId":"${f.noteId}","projectId":"${f.projectId}","proposals":[],"utterances":[]}}""",
                listOf(MeetingAnalysisRegion.RELATIONS),
            ),
        )

        assertThatThrownBy { approve(command()) }.isInstanceOf(ProjectKnowledgeConflictException::class.java)
        assertThat(approvals.findByNoteId(f.noteId)).isNull()
    }

    @Test
    fun `확정 뒤 원장에 덧붙은 관계는 지식에 옮기고 닫히면 닫으며 콜백에서 온 관계는 건드리지 않는다`() {
        val (actionRef, decisionRef, excludedRef) = listOf(action, decision, excluded).map {
            requireNotNull(it.originalProposalRef)
        }
        val result = approve(command())
        val taskRef = result.items.single { it.review.itemId == action.itemId }.approved
        val before = approvalVersion()

        appendRelations(
            AppendRelationEventsCommand(
                f.noteId,
                TSID.Factory.getTsid().toString(),
                listOf(
                    event(RelationEventType.ASSERTED, actionRef, decisionRef, "SUPPORTS"),
                    event(RelationEventType.ASSERTED, decisionRef, excludedRef, "SUPPORTS"),
                ),
            ),
        )

        val late = knowledgeView.relations(f.projectId).single { it.kind == "SUPPORTS" }
        assertThat(late.source).isEqualTo(taskRef)
        assertThat(late.target.itemId).isEqualTo(decision.itemId)
        assertThat(late.reason).isNull()
        assertThat(late.current).isTrue()
        assertThat(approvalVersion()).isEqualTo(before + 1)

        appendRelations(
            AppendRelationEventsCommand(
                f.noteId,
                TSID.Factory.getTsid().toString(),
                listOf(event(RelationEventType.WITHDRAWN, actionRef, decisionRef, "SUPPORTS")),
            ),
        )

        val relations = knowledgeView.relations(f.projectId)
        assertThat(relations.single { it.id == late.id }.current).isFalse()
        assertThat(relations.single { it.kind == "DEPENDS_ON" }.current).isTrue()
        assertThat(approvalVersion()).isEqualTo(before + 2)
    }

    private fun event(
        type: RelationEventType,
        source: ReviewOriginalProposalRef,
        target: ReviewOriginalProposalRef,
        kind: String,
    ) = RelationEventDraft(
        type,
        RelationEventActor.AI,
        ProposalKey(source.proposalId, source.revision),
        ProposalKey(target.proposalId, target.revision),
        kind,
        1,
        "뒷받침",
        "sequence:1",
        null,
    )

    private fun projectRelation(source: MeetingReviewItem, target: KnowledgeReference, segmentId: String) =
        """{"source":${reference(source)},""" +
            """"target":{"type":"APPROVED","itemId":"${target.itemId}","revision":${target.revision}},""" +
            """"kind":"REPLACES","label":"대체","definitionVersion":1,"judgment":"PROPOSED","endsTarget":true,""" +
            """"reason":"회의에서 바꿈","conditions":null,"citations":["$segmentId"]}"""

    private fun relationsResult(vararg relations: String, projectRelations: List<String> = emptyList()) =
        """{"contexts":[],"relations":[${relations.joinToString(",")}],""" +
            """"projectRelations":[${projectRelations.joinToString(",")}]}"""

    private fun relation(source: MeetingReviewItem, target: MeetingReviewItem, judgment: String, segmentId: String) =
        """{"source":${reference(source)},"target":${reference(target)},"kind":"DEPENDS_ON","label":"의존",""" +
            """"definitionVersion":1,"reason":"회의에서 확인","judgment":"$judgment","citations":["$segmentId"]}"""

    private fun reference(item: MeetingReviewItem) = requireNotNull(item.originalProposalRef).let {
        """{"proposalId":"${it.proposalId}","revision":${it.revision}}"""
    }

    private fun item(
        original: ProposalRevisionProjection,
        segmentId: String,
        included: Boolean,
        assignee: Assignee? = null,
    ) = MeetingReviewItem(
        TSID.Factory.getTsid().toString(),
        1,
        original.kind,
        original.content,
        included,
        listOf(ReviewCitation(segmentId, CitationRole.SUPPORTS)),
        ReviewOriginalProposalRef(original.proposalId, original.revision),
        null,
        assignee = assignee,
        projectSelected = included,
    )

    private fun delta(kind: ProposalKind, content: String, segmentId: String) = ProposalDelta(
        CreateOperation,
        null,
        kind,
        content,
        emptyList(),
        listOf(Citation(segmentId, CitationRole.SUPPORTS, "{}")),
        "{}",
        "{}",
    )
}
