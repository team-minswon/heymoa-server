package com.heymoa.analysis.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.mockserver.MockServers
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.tsid.TSID
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.concurrent.TimeUnit

class RequestMeetingAnalysisHandlerIT(
    private val handler: RequestMeetingAnalysisHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val notes: NoteRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val apply: ApplyTranscriptAnalysisRunService,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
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
    fun `종료 경계까지 발화가 반영되기 전에는 요청하지 않고 반영되면 요청한다`() {
        val f = endedMeeting()
        val session = requireNotNull(sessions.save(TranscriptionSession.create(f.noteId, Instant.now())).id)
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
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        return f
    }
}
