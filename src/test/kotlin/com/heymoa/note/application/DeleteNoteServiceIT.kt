package com.heymoa.note.application

import com.heymoa.analysis.application.CaptureMeetingAnalysisRequestHandler
import com.heymoa.analysis.application.EndedMeetingQueryDao
import com.heymoa.analysis.application.GetMeetingAnalysisRequestBodyService
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.ReceiveMeetingAnalysisCallbackService
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.analysis.presentation.api.MeetingAnalysisCallbackReader
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.infra.DiarizationProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.NoteStore
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.fixture.meetingAnalysisResponse
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

class DeleteNoteServiceIT(
    private val deleteNote: DeleteNoteService,
    private val outboxEvents: OutboxEventStore,
    private val notes: NoteStore,
    private val diarization: DiarizationProperties,
    private val transactionManager: PlatformTransactionManager,
    private val fixtures: Fixtures,
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val flow: com.heymoa.analysis.application.ReadMeetingAnalysisFlowHandler,
    private val jdbc: JdbcTemplate,
    private val knowledge: ProjectKnowledgeRepository,
    private val analysisRequests: MeetingAnalysisRequestRepository,
    private val requestBody: GetMeetingAnalysisRequestBodyService,
    private val endedMeetings: EndedMeetingQueryDao,
    private val callbackReader: MeetingAnalysisCallbackReader,
    private val receiveCallback: ReceiveMeetingAnalysisCallbackService,
    private val mapper: ObjectMapper,
    private val systemDeletion: NoteDeletionHandler,
) : AbstractIntegrationTest() {
    @Test
    fun `이전 회의 삭제로 중단된 요약은 바로 재시도하고 이미 성공한 요약은 보존한다`() {
        listOf(false, true).forEach { summaryReady ->
            val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
            val survivor = fixtures.note(f.project)
            val survivorId = requireNotNull(survivor.id)
            jdbc.update("UPDATE notes SET meeting_status = 'ENDED', meeting_ended_at = now() WHERE id = ?", survivorId)
            fixtures.proposals(survivorId, ProposalKind.DECISION to "생존 결정")
            val summary = if (summaryReady) {
                arrayOf("""{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"fixture","result":{}}""")
            } else {
                emptyArray()
            }
            val request = fixtures.meetingAnalysisV2(
                survivor,
                f.userId,
                listOf(com.heymoa.shared.domain.MeetingAnalysisRegion.SUMMARY),
                *summary,
            )
            jdbc.update(
                "UPDATE meeting_analysis_requests SET " +
                    "request_body = jsonb_set(request_body::jsonb, '{inputs,priorNotes}', " +
                    "jsonb_build_array(jsonb_build_object('noteId', CAST(? AS text))))::text, " +
                    "callback_body = jsonb_set(callback_body::jsonb, '{status}', '\"RUNNING\"'::jsonb)::text, " +
                    "settled_at = NULL WHERE id = ?",
                f.noteId,
                request.id,
            )

            deleteNote(f.userId, f.noteId)

            val current = flow.flow(survivorId)
            assertThat(current.status).isEqualTo(
                if (summaryReady) {
                    com.heymoa.shared.domain.MeetingAnalysisFlowStatus.REVIEWABLE
                } else {
                    com.heymoa.shared.domain.MeetingAnalysisFlowStatus.ANALYSIS_FAILED
                },
            )
            assertThat(current.regions.first().state).isEqualTo(
                if (summaryReady) {
                    com.heymoa.shared.domain.MeetingAnalysisRegionState.SUCCEEDED
                } else {
                    com.heymoa.shared.domain.MeetingAnalysisRegionState.FAILED
                },
            )
            if (!summaryReady) {
                val retryId = TestTsid.of("retry-after-delete")
                assertThat(capture.retryable(f.userId, survivorId, retryId)).doesNotContain(f.noteId)
                assertThat(analysisRequests.findById(retryId)).isNotNull()
            }
        }
    }

    @Test
    fun `회의 화자로 풀리던 사람 담당과 할 일 이력은 출처 삭제 후에도 같은 사람으로 남는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val assignee = fixtures.speakerLabelResolvedTo(f)
        val task = fixtures.task(f.projectId, "담당을 보존할 할 일", assignee = assignee)

        deleteNote(f.userId, f.noteId)

        assertThat(knowledge.findTask(f.projectId, requireNotNull(task.id))?.assignee)
            .isEqualTo(Assignee.user(f.userId))
        assertThat(
            jdbc.queryForObject(
                "SELECT assignee_id FROM project_task_revisions WHERE task_id = ?",
                String::class.java,
                task.id,
            ),
        ).isEqualTo(f.userId)
    }

    @Test
    fun `노트를 지우면 녹음 정리 둘과 ai 삭제 알림 하나가 아웃박스에 남는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val noteId = requireNotNull(f.note.id)
        val userId = requireNotNull(f.user.id)
        val requestIds = List(2) { fixtures.meetingAnalysis(f.note, userId).id }

        deleteNote(userId, noteId)

        val rows = outboxEvents.findAll()
        assertThat(rows).allSatisfy { assertThat(it.aggregateId).isEqualTo(noteId) }
        val deleted = rows.single { it.eventType == NoteOutboxEvent.NOTE_DELETED.name }
        assertThat(deleted.payload["noteId"]).isEqualTo(noteId)
        assertThat(deleted.payload["analysisRequestIds"] as List<*>).containsExactlyInAnyOrderElementsOf(requestIds)
        assertThat(deleted.payload["analysisRequestIdsTruncated"]).isEqualTo(false)
        val deletedAt = Instant.parse(deleted.payload["deletedAt"] as String)

        val purges = rows.filter { it.eventType == NoteOutboxEvent.NOTE_AUDIO_PURGE.name }
            .sortedBy { it.nextAttemptAt }
        assertThat(purges).hasSize(2)
        // 본문의 시각은 나노초까지이고, DB 는 마이크로초로 반올림해 저장합니다(자르지 않습니다)
        assertThat(purges[0].nextAttemptAt).isCloseTo(deletedAt, within(1, ChronoUnit.MICROS))
        // 둘째는 삭제 순간 조립 중이던 잡이 lease 안에 올린 고아 합본을 줍는다
        assertThat(Duration.between(deletedAt, purges[1].nextAttemptAt)).isGreaterThan(diarization.leaseDuration)
    }

    @Test
    fun `아직 큐에 있는 분석 요청이 있어도 노트를 지우고 ai 삭제 알림에 그 요청 ID 를 싣는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val noteId = requireNotNull(f.note.id)
        val userId = requireNotNull(f.user.id)
        val requestId = TestTsid.of("queued")
        capture(userId, noteId, requestId)

        deleteNote(userId, noteId)

        assertThat(notes.existsById(noteId)).isFalse()
        val rows = outboxEvents.findAll()
        val deleted = rows.single { it.eventType == NoteOutboxEvent.NOTE_DELETED.name }
        assertThat(deleted.payload["analysisRequestIds"] as List<*>).containsExactly(requestId)
        // 요청 발행은 그대로 나간다. ai 가 본문을 되받으려 하면 404 를 받고 버린다
        assertThat(rows.single { it.aggregateId == requestId }.eventType).isEqualTo("MEETING_ANALYSIS_REQUESTED")
    }

    @Test
    fun `삭제 트랜잭션이 롤백되면 아웃박스도 남지 않는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val noteId = requireNotNull(f.note.id)

        TransactionTemplate(transactionManager).executeWithoutResult { status ->
            deleteNote(requireNotNull(f.user.id), noteId)
            status.setRollbackOnly()
        }

        assertThat(notes.existsById(noteId)).isTrue()
        assertThat(outboxEvents.findAll()).isEmpty()
    }

    @Test
    fun `승인 결정의 원래 명제와 인용을 지워도 항목과 할 일 이력은 프로젝트에 남는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val proposal = fixtures.proposals(f.noteId, ProposalKind.DECISION to "승계한 결정").single()
        val approval = fixtures.meetingApproval(f, requestBody = "회의의 비공개 요청 원문")
        val node = fixtures.approvedNodes(
            f,
            ProposalKind.DECISION to "승계한 결정",
            approval = approval,
            origins = listOf(
                ReviewOriginalProposalRef(proposal.proposalId, proposal.revision),
            ),
        ).single()
        jdbc.update(
            "INSERT INTO meeting_review_item_citations(item_id, segment_id, role) SELECT ?, id, 'SUPPORTS' FROM transcript_segments WHERE note_id = ?",
            node.itemId,
            f.noteId,
        )
        val task = fixtures.task(
            f.projectId,
            "독립 할 일",
            approvalId = approval.id,
            assignee = Assignee.speaker(f.noteId, "1"),
        )

        deleteNote(f.userId, f.noteId)

        assertThat(knowledge.findNode(f.projectId, node.itemId)?.toItem()?.content).isEqualTo("승계한 결정")
        assertThat(
            jdbc.queryForObject("SELECT note_id FROM meeting_approvals WHERE id = ?", String::class.java, approval.id),
        ).isNull()
        assertThat(
            jdbc.queryForObject(
                "SELECT request_body FROM meeting_approvals WHERE id = ?",
                String::class.java,
                approval.id,
            ),
        ).isEqualTo("{}")
        assertThat(
            jdbc.queryForObject(
                "SELECT proposal_id FROM meeting_review_items WHERE item_id = ?",
                String::class.java,
                node.itemId,
            ),
        ).isNull()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM meeting_review_item_citations WHERE item_id = ?",
                Int::class.java,
                node.itemId,
            ),
        ).isZero()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM project_task_revisions WHERE task_id = ?",
                Int::class.java,
                task.id,
            ),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForObject("SELECT assignee_id FROM project_tasks WHERE id = ?", String::class.java, task.id),
        ).isNull()
        assertThat(
            jdbc.queryForObject(
                "SELECT assignee_id FROM project_task_revisions WHERE task_id = ?",
                String::class.java,
                task.id,
            ),
        ).isNull()
    }

    @Test
    fun `노트 삭제는 프로젝트에 추가하지 않은 결정을 지우고 승인한 결정만 보존한다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val (selected, unselected) = fixtures.approvedNodes(
            f,
            ProposalKind.DECISION to "프로젝트에 추가한 결정",
            ProposalKind.DECISION to "회의에만 남긴 결정",
        )
        jdbc.update("UPDATE meeting_review_items SET project_selected = false WHERE item_id = ?", unselected.itemId)

        deleteNote(f.userId, f.noteId)

        assertThat(knowledge.findNode(f.projectId, selected.itemId)?.toItem()?.content)
            .isEqualTo("프로젝트에 추가한 결정")
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM meeting_review_items WHERE item_id = ?",
                Int::class.java,
                unselected.itemId,
            ),
        ).isZero()
        assertThat(
            jdbc.queryForList(
                "SELECT item_id FROM project_knowledge_deletion_changes WHERE project_id = ?",
                String::class.java,
                f.projectId,
            ),
        ).contains(selected.itemId).doesNotContain(unselected.itemId)
    }

    @Test
    fun `분석 요청 ID 가 페이로드 상한을 넘기면 목록을 비우고 잘렸다고 표시한다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val userId = requireNotNull(f.user.id)
        // 13자 ID 150개면 JSON 으로 2,048자를 넘는다
        repeat(150) { fixtures.meetingAnalysis(f.note, userId) }

        deleteNote(userId, requireNotNull(f.note.id))

        val deleted = outboxEvents.findAll().single { it.eventType == NoteOutboxEvent.NOTE_DELETED.name }
        assertThat(deleted.payload["analysisRequestIds"] as List<*>).isEmpty()
        assertThat(deleted.payload["analysisRequestIdsTruncated"]).isEqualTo(true)
    }

    @Test
    fun `다른 회의의 옛 입력에 복사된 삭제 회의는 비우고 지연 콜백과 성공 결과 대체 조회도 차단한다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val survivor = fixtures.note(f.project, "생존 회의")
        val affected = fixtures.meetingAnalysis(survivor, f.userId)
        val otherSurvivor = fixtures.note(f.project, "입력이 무관한 회의")
        val unrelated = fixtures.meetingAnalysis(otherSurvivor, f.userId)
        jdbc.update(
            "UPDATE meeting_analysis_requests SET request_body = jsonb_set(request_body::jsonb, '{inputs,priorNotes}', jsonb_build_array(jsonb_build_object('noteId', CAST(? AS text), 'content', '삭제할 회의 원문')))::text WHERE id = ?",
            f.noteId,
            affected.id,
        )
        val response = meetingAnalysisResponse(
            mapper,
            affected.requestBody,
            terminal = true,
        )
        val command = callbackReader.read(affected.id, response.toString())

        deleteNote(f.userId, f.noteId)

        val stored = requireNotNull(analysisRequests.findById(affected.id))
        assertThat(stored.inputInvalidated).isTrue()
        val current = flow.currentRequest(
            requireNotNull(survivor.id),
            com.heymoa.shared.domain.MeetingAnalysisRegion.RELATIONS,
        )
        assertThat(current?.id).isEqualTo(affected.id)
        assertThat(stored.requestBody).doesNotContain(f.noteId, "삭제할 회의 원문")
        assertThatThrownBy { requestBody(affected.id) }
            .isInstanceOf(MeetingAnalysisRequestNotFoundException::class.java)
        assertThatThrownBy { receiveCallback(affected.id, command) }
            .isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
        assertThat(endedMeetings.findRelationsCallbacks(listOf(requireNotNull(survivor.id)))).isEmpty()
        assertThat(analysisRequests.findById(unrelated.id)?.inputInvalidated).isFalse()
        assertThat(endedMeetings.findRelationsCallbacks(listOf(requireNotNull(otherSurvivor.id))))
            .extracting<String> { it.requestId }.containsExactly(unrelated.id)
        assertThat(notes.existsById(requireNotNull(survivor.id))).isTrue()
    }

    @Test
    fun `관리자가 아닌 멤버의 노트 삭제는 403 이고 아무것도 바뀌지 않는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.MEMBER)

        assertThatThrownBy { deleteNote(f.userId, f.noteId) }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)

        assertThat(notes.existsById(f.noteId)).isTrue()
        assertThat(outboxEvents.findAll().filter { it.aggregateId == f.noteId }).isEmpty()
    }

    @Test
    fun `시스템 진입점은 권한을 보지 않고 같은 연쇄로 지우며 두 번째는 건너뛴다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.MEMBER)

        assertThat(systemDeletion.deleteBySystem(f.noteId, f.userId)).isTrue()
        assertThat(systemDeletion.deleteBySystem(f.noteId, f.userId)).isFalse()

        assertThat(notes.existsById(f.noteId)).isFalse()
        assertThat(outboxEvents.findAll().filter { it.aggregateId == f.noteId }.map { it.eventType })
            .containsExactlyInAnyOrder(
                NoteOutboxEvent.NOTE_AUDIO_PURGE.name,
                NoteOutboxEvent.NOTE_AUDIO_PURGE.name,
                NoteOutboxEvent.NOTE_DELETED.name,
            )
    }
}
