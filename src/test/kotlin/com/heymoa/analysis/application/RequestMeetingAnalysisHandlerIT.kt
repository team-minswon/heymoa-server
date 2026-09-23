package com.heymoa.analysis.application

import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.NoteRepository
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.TranscriptAnalysisDropReason
import com.heymoa.proposal.domain.TranscriptAnalysisRunStatus
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.mockserver.MockServers
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import io.hypersistence.tsid.TSID
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RequestMeetingAnalysisHandlerIT(
    private val handler: RequestMeetingAnalysisHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val notes: NoteRepository,
    private val segments: TranscriptSegmentRepository,
    private val apply: ApplyTranscriptAnalysisRunService,
    private val fixtures: Fixtures,
    private val sessions: TranscriptionSessionJpaRepository,
    private val diarizations: DiarizationJobRepository,
    private val sources: MeetingAnalysisSourceQueryDao,
) : AbstractIntegrationTest() {
    @Test
    fun `한 번도 연결하지 않은 READY 세션을 종료해도 분석을 이분간 기다리지 않는다`() {
        val f = endedMeeting()
        val ready = fixtures.session(f.noteId)
        ready.interrupt(TranscriptionSessionEndReason.MEETING_ENDED, Instant.now())
        sessions.saveAndFlush(ready)
        MockServers.ai.enqueue(MockResponse().setResponseCode(500))

        assertThat(handler.request(f.noteId)).isNotNull()
    }

    @Test
    fun `회의 시작자로 요청 행을 보관하고 보내며 전송이 실패해도 요청 행은 남는다`() {
        val f = endedMeeting()
        MockServers.ai.enqueue(MockResponse().setResponseCode(500))

        val requestId = handler.request(f.noteId)

        val stored = requireNotNull(requests.findById(requireNotNull(requestId)))
        assertThat(stored.requestedBy).isEqualTo(f.userId)
        assertThat(stored.runId).isNull()
        val sent = requireNotNull(MockServers.ai.takeRequest(5, TimeUnit.SECONDS))
        assertThat(sent.path).isEqualTo("/internal/v1/meeting-analyses")
        assertThat(sent.body.readUtf8()).isEqualTo(stored.requestBody)
    }

    @Test
    fun `요청 행이 이미 있으면 자동 요청하지 않는다`() {
        val f = endedMeeting()
        val completed = fixtures.meetingAnalysis(f.note, f.userId)

        assertThat(handler.request(f.noteId)).isNull()

        assertThat(requests.findLatestByNoteId(f.noteId)?.id).isEqualTo(completed.id)
    }

    @Test
    fun `자동 계기 둘이 동시에 와도 요청 행은 하나만 보관한다`() {
        val f = endedMeeting()
        MockServers.ai.enqueue(MockResponse().setResponseCode(500))
        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val results = (1..2).map {
                executor.submit<String?> {
                    barrier.await(5, TimeUnit.SECONDS)
                    handler.request(f.noteId)
                }
            }.map { it.get(15, TimeUnit.SECONDS) }

            assertThat(results.filterNotNull()).hasSize(1)
            assertThat(requests.findLatestByNoteId(f.noteId)?.id).isEqualTo(results.filterNotNull().single())
            assertThat(MockServers.ai.takeRequest(5, TimeUnit.SECONDS)).isNotNull()
            assertThat(MockServers.ai.takeRequest(200, TimeUnit.MILLISECONDS)).isNull()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `종료 경계까지 발화가 반영되기 전에는 요청하지 않고 반영되면 요청한다`() {
        val f = endedMeeting()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        segments.save(TranscriptSegment.create(session, f.noteId, 1, "발화", 0, 1_000))

        assertThat(handler.request(f.noteId)).isNull()

        val runId = TSID.Factory.getTsid().toString()
        apply(ApplyTranscriptAnalysisRunCommand(f.noteId, runId, 1, 1, emptyList(), emptyList()))
        MockServers.ai.enqueue(MockResponse().setResponseCode(500))
        assertThat(handler.request(f.noteId)).isNotNull()
    }

    @Test
    fun `실시간 분석이 항목 일부를 버린 구간도 반영된 것으로 보고 요청한다`() {
        val noteId = coveredWith(TranscriptAnalysisRunStatus.PARTIAL_RECORDED)
        MockServers.ai.enqueue(MockResponse().setResponseCode(500))

        assertThat(handler.request(noteId)).isNotNull()
    }

    @Test
    fun `실시간 분석이 항목을 모두 버린 구간도 반영된 것으로 보고 요청한다`() {
        val noteId = coveredWith(TranscriptAnalysisRunStatus.REJECTED_OUTPUT)
        MockServers.ai.enqueue(MockResponse().setResponseCode(500))

        assertThat(handler.request(noteId)).isNotNull()
    }

    @Test
    fun `apply 가 거절된 구간이 있으면 요청하지 않는다`() {
        val noteId = coveredWith(TranscriptAnalysisRunStatus.REJECTED_INVALID)

        assertThat(handler.request(noteId)).isNull()
    }

    /** 화자 분리가 끝난 회의의 발화 1..3 을 실행 셋이 빈틈없이 덮고, 가운데 실행만 [middle] 상태다. */
    private fun coveredWith(middle: TranscriptAnalysisRunStatus): String {
        val f = endedMeeting()
        diarizations.save(DiarizationJob.create(f.noteId).apply { awaitReview(DiarizationOutcome.SUCCEEDED) })
        val session = requireNotNull(fixtures.session(f.noteId).id)
        for (sequence in 1L..3L) {
            val segment = segments.save(TranscriptSegment.create(session, f.noteId, sequence, "발화", 0, 1_000))
            val status = if (sequence == 2L) middle else TranscriptAnalysisRunStatus.APPLIED
            val content = if (status == TranscriptAnalysisRunStatus.REJECTED_INVALID) "" else "내용"
            val citation = Citation(requireNotNull(segment.id), CitationRole.SUPPORTS, "{}")
            val delta = ProposalDelta(
                CreateOperation,
                null,
                ProposalKind.DECISION,
                content,
                emptyList(),
                listOf(citation),
                "{}",
                "{}",
            )
            val deltas = if (status == TranscriptAnalysisRunStatus.REJECTED_OUTPUT) emptyList() else listOf(delta)
            val drops = when (status) {
                TranscriptAnalysisRunStatus.PARTIAL_RECORDED, TranscriptAnalysisRunStatus.REJECTED_OUTPUT ->
                    listOf(TranscriptAnalysisDropReason.SCHEMA_INVALID)

                else -> emptyList()
            }
            val runId = TSID.Factory.getTsid().toString()
            runCatching { apply(ApplyTranscriptAnalysisRunCommand(f.noteId, runId, sequence, sequence, deltas, drops)) }
        }
        assertThat(sources.findByNoteId(f.noteId).runs.map { it.status })
            .containsExactly(TranscriptAnalysisRunStatus.APPLIED, middle, TranscriptAnalysisRunStatus.APPLIED)
        return f.noteId
    }

    private fun endedMeeting(): MemberWithNote {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        return f
    }
}
