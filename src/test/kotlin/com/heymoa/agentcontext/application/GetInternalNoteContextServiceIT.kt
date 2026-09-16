package com.heymoa.agentcontext.application

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.MeetingItem
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.analysis.infra.persistence.MeetingItemJpaRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class GetInternalNoteContextServiceIT(
    private val service: GetInternalNoteContextService,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val meetingItemJpaRepository: MeetingItemJpaRepository,
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
    private val transcriptSegmentJpaRepository: TranscriptSegmentJpaRepository,
    private val fixtures: Fixtures,
    private val reviews: com.heymoa.analysis.application.MeetingReviewRepository,
    private val notes: com.heymoa.note.application.NoteRepository,
    private val approve: com.heymoa.project.application.ApproveMeetingReviewService,
    private val updateTask: com.heymoa.project.application.UpdateProjectTaskService,
) : AbstractIntegrationTest() {

    @Test
    fun `전사를 시간순으로, 성공한 분석과 함께 반환한다`() {
        val fixture = fixtures.memberWithNote()
        val session = TranscriptionSession.create(fixture.noteId, Instant.now().plusSeconds(600))
        session.activate(Instant.now(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        transcriptionSessionJpaRepository.saveAndFlush(session)
        val sessionId = requireNotNull(session.id)
        transcriptSegmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(sessionId, fixture.noteId, 2, "둘째 발화", 5000, 8000),
        )
        transcriptSegmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(sessionId, fixture.noteId, 1, "첫 발화", 0, 4000),
        )
        saveSucceededJob(fixture.noteId)

        val context = service(fixture.noteId)

        assertThat(context.noteId).isEqualTo(fixture.noteId)
        assertThat(context.transcript.map { it.text }).containsExactly("첫 발화", "둘째 발화")
        assertThat(context.transcript.map { it.startMs }).containsExactly(0L, 5000L)
        assertThat(context.analysis?.overview).isEqualTo("- 개요 하나\n- 개요 둘")
        assertThat(jacksonObjectMapper().writeValueAsString(context))
            .contains("\"candidateLedger\":{\"snapshotKey\":")
            .contains("\"candidates\":[]")
    }

    /**
     * 챗봇 프롬프트는 문자열을 받는다. 구조화 레코드가 원본이고 markdown은 렌더링해서 만든다 —
     * 근거(segmentId)는 넣지 않는다.
     */
    @Test
    fun `항목 목록을 kind별 markdown 문자열로 렌더한다`() {
        val fixture = fixtures.memberWithNote()
        saveSucceededJob(fixture.noteId)

        val analysis = requireNotNull(service(fixture.noteId).analysis)

        assertThat(analysis.overview).isEqualTo("- 개요 하나\n- 개요 둘")
        assertThat(analysis.actionItems).isEqualTo("- 원인을 좁힌다")
        assertThat(analysis.decisions).isEqualTo("- 결제부터 본다")
    }

    /** 항목이 하나도 없는 분석에서도 예외 없이 빈 문자열을 준다 — 예전 requireNotNull이 있던 자리다. */
    @Test
    fun `항목이 없는 성공 분석은 빈 문자열을 준다`() {
        val fixture = fixtures.memberWithNote()
        analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(fixture.noteId).apply { markSucceeded() })

        val analysis = requireNotNull(service(fixture.noteId).analysis)

        assertThat(analysis.overview).isEmpty()
        assertThat(analysis.actionItems).isEmpty()
        assertThat(analysis.decisions).isEmpty()
    }

    @Test
    fun `재분석이 실패해도 이전 성공 요약을 유지한다`() {
        val fixture = fixtures.memberWithNote()
        saveSucceededJob(fixture.noteId)
        val retriedAndFailed = AnalysisJob.create(fixture.noteId)
        retriedAndFailed.markFailed("LLM_PROVIDER_ERROR", "장애")
        analysisJobJpaRepository.saveAndFlush(retriedAndFailed)

        val context = service(fixture.noteId)

        assertThat(context.analysis?.overview).isEqualTo("- 개요 하나\n- 개요 둘")
    }

    @Test
    fun `분석 전이거나 실패한 분석뿐이면 analysis가 null이다`() {
        val fixture = fixtures.memberWithNote()
        val job = AnalysisJob.create(fixture.noteId)
        job.markFailed("LLM_PROVIDER_ERROR", "장애")
        analysisJobJpaRepository.saveAndFlush(job)

        val context = service(fixture.noteId)

        assertThat(context.transcript).isEmpty()
        assertThat(context.analysis).isNull()
    }

    @Test
    fun `노트가 없으면 예외를 던진다`() {
        assertThatThrownBy { service("0000000000000") }
            .isInstanceOf(NoteNotFoundException::class.java)
    }

    @Test
    fun `새 흐름 노트는 확정 전 검토본의 포함 항목과 SUMMARY 를 승인 전 표시와 함께 싣는다`() {
        val fixture = fixtures.memberWithNote()
        reviews.save(
            com.heymoa.analysis.domain.MeetingReview.create(
                fixture.noteId,
                listOf(
                    reviewItem(ProposalKind.DECISION, "목요일에 배포한다", fixture.userId),
                    reviewItem(ProposalKind.ACTION_ITEM, "체크리스트를 만든다", fixture.userId),
                    reviewItem(ProposalKind.ISSUE, "뺀 이슈", fixture.userId, included = false),
                ),
            ),
        )
        fixtures.meetingAnalysis(fixture.note, fixture.userId, summaryResult = SUMMARY)

        val analysis = requireNotNull(service(fixture.noteId).analysis)

        assertThat(analysis.pendingApproval).isTrue()
        assertThat(analysis.overview).isEqualTo("배포 준비를 정리했다\n목요일 배포로 정했다")
        assertThat(analysis.decisions).isEqualTo("- 목요일에 배포한다")
        assertThat(analysis.actionItems).isEqualTo("- 체크리스트를 만든다")
    }

    @Test
    fun `확정 뒤에는 동결 항목과 승격된 할 일의 현재 상태를 싣는다`() {
        val fixture = fixtures.memberWithNote()
        fixture.note.startMeetingBy(fixture.userId)
        fixture.note.endMeetingBy(fixture.userId, Instant.now())
        notes.save(fixture.note)
        val review = reviews.save(
            com.heymoa.analysis.domain.MeetingReview.create(
                fixture.noteId,
                listOf(reviewItem(ProposalKind.ACTION_ITEM, "체크리스트를 만든다", fixture.userId)),
            ),
        )
        fixtures.meetingAnalysis(fixture.note, fixture.userId, relationsResult = """{"contexts":[],"relations":[]}""")
        val result = approve(
            com.heymoa.project.application.dto.ApproveMeetingReviewCommand(
                fixture.userId,
                fixture.noteId,
                TSID.Factory.getTsid().toString(),
                requireNotNull(review.id),
                review.revision,
                "확정",
            ),
        )
        val task = result.items.single().approved
        updateTask(
            com.heymoa.project.application.dto.UpdateProjectTaskCommand(
                fixture.userId,
                fixture.workspaceId,
                fixture.projectId,
                task.itemId,
                task.revision,
                "체크리스트를 만든다",
                KnowledgeTaskStatus.COMPLETED,
                null,
                null,
            ),
        )

        val analysis = requireNotNull(service(fixture.noteId).analysis)

        assertThat(analysis.pendingApproval).isFalse()
        assertThat(analysis.actionItems).isEqualTo("- 체크리스트를 만든다 (완료)")
    }

    private fun reviewItem(kind: ProposalKind, content: String, userId: String, included: Boolean = true) =
        com.heymoa.analysis.domain.MeetingReviewItem(
            TSID.Factory.getTsid().toString(),
            1,
            kind,
            content,
            included,
            emptyList(),
            null,
            userId,
        )

    private fun saveSucceededJob(noteId: String) {
        val job = analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(noteId).apply { markSucceeded() })
        val analysisId = requireNotNull(job.id)
        meetingItemJpaRepository.saveAllAndFlush(
            listOf(
                MeetingItem.create(analysisId, noteId, MeetingItemKind.OVERVIEW, 0, "개요 하나"),
                MeetingItem.create(analysisId, noteId, MeetingItemKind.OVERVIEW, 1, "개요 둘"),
                MeetingItem.create(analysisId, noteId, MeetingItemKind.ACTION_ITEM, 0, "원인을 좁힌다"),
                MeetingItem.create(analysisId, noteId, MeetingItemKind.DECISION, 0, "결제부터 본다"),
            ),
        )
    }

    private companion object {
        const val SUMMARY =
            """{"clusters":[{"ordinal":1,"agenda":null,"center":null,"members":[],"relations":[],"also":[],""" +
                """"signals":{"proposals":0,"conclusions":0,"open":0,"agendaSequence":null}}],""" +
                """"headline":{"text":"배포 준비를 정리했다","clusters":[1]},""" +
                """"lead":[{"text":"목요일 배포로 정했다","clusters":[1]}],""" +
                """"paragraphs":[{"ordinal":1,"topic":"배포","slots":{"decisions":[],"actions":[],"issues":[],""" +
                """"observations":[]},"sentences":[],"open":[]}]}"""
    }
}
