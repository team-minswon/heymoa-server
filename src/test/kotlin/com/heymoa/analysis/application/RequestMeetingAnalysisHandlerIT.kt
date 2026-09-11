package com.heymoa.analysis.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.mockserver.MockServers
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.concurrent.TimeUnit

class RequestMeetingAnalysisHandlerIT(
    private val handler: RequestMeetingAnalysisHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val notes: NoteRepository,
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
    fun `최신 요청이 아직 종결 전이면 새 요청을 만들지 않는다`() {
        val f = endedMeeting()
        val pending = fixtures.meetingAnalysis(f.note, f.userId, callback = false)

        assertThat(handler.request(f.noteId)).isNull()

        assertThat(requests.findLatestByNoteId(f.noteId)?.id).isEqualTo(pending.id)
    }

    private fun endedMeeting(): MemberWithNote {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        return f
    }
}
