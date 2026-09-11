package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.mockserver.MockServers
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.concurrent.TimeUnit

class RequestMeetingAnalysisServiceIT(
    private val service: RequestMeetingAnalysisService,
    private val requests: MeetingAnalysisRequestRepository,
    private val notes: NoteRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `분석이 실패한 노트는 회의 시작자가 다시 요청하면 새 요청 행을 보관하고 보낸다`() {
        val f = endedMeeting()
        fixtures.meetingAnalysis(f.note, f.userId, relations = MeetingRegionStatus.FAILED)
        MockServers.ai.enqueue(MockResponse().setResponseCode(500))

        val requestId = service(f.userId, f.noteId)

        assertThat(requests.findLatestByNoteId(f.noteId)?.id).isEqualTo(requestId)
        val sent = requireNotNull(MockServers.ai.takeRequest(5, TimeUnit.SECONDS))
        assertThat(sent.path).isEqualTo("/internal/v1/meeting-analyses")
    }

    @Test
    fun `검토 가능한 노트와 회의 시작자가 아닌 사람의 재요청은 거절한다`() {
        val f = endedMeeting()
        val reviewable = fixtures.meetingAnalysis(f.note, f.userId)

        assertThatThrownBy { service(f.userId, f.noteId) }
            .isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
        val peer = fixtures.addMember(f.workspace)
        assertThatThrownBy { service(requireNotNull(peer.id), f.noteId) }
            .isInstanceOf(NotMeetingStarterException::class.java)

        assertThat(requests.findLatestByNoteId(f.noteId)?.id).isEqualTo(reviewable.id)
    }

    private fun endedMeeting(): MemberWithNote {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        return f
    }
}
