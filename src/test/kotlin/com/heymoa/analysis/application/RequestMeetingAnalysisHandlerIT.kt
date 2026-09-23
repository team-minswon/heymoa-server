package com.heymoa.analysis.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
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

    private fun endedMeeting(): MemberWithNote {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        return f
    }
}
