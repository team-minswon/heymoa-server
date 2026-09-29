package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.NoteRepository
import com.heymoa.outbox.infra.persistence.OutboxEventJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.mockserver.MockServers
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
    private val outboxEvents: OutboxEventJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `분석이 실패한 노트는 멤버가 다시 요청하면 새 요청 행과 발행 이벤트를 남긴다`() {
        val f = endedMeeting()
        fixtures.meetingAnalysis(f.note, f.userId, relations = MeetingRegionStatus.FAILED)

        val result = service(f.userId, f.noteId)

        assertThat(requests.findLatestByNoteId(f.noteId)?.id).isEqualTo(result.requestId)
        // **요청을 보낸 뒤**의 상태다. 화면이 이 값을 스스로 정하지 않게 서버가 싣는다.
        assertThat(result.flowStatus).isEqualTo(MeetingAnalysisFlowStatus.ANALYZING)
        val event = outboxEvents.findAll().single()
        assertThat(event.eventType).isEqualTo("MEETING_ANALYSIS_REQUESTED")
        assertThat(event.aggregateId).isEqualTo(result.requestId)
        assertThat(MockServers.ai.takeRequest(200, TimeUnit.MILLISECONDS)).isNull()
    }

    @Test
    fun `회의 시작자가 아닌 멤버도 실패한 분석을 다시 요청한다`() {
        val f = endedMeeting()
        fixtures.meetingAnalysis(f.note, f.userId, relations = MeetingRegionStatus.FAILED)
        val peer = requireNotNull(fixtures.addMember(f.workspace).id)

        val result = service(peer, f.noteId)

        assertThat(requests.findLatestByNoteId(f.noteId)?.id).isEqualTo(result.requestId)
        assertThat(result.flowStatus).isEqualTo(MeetingAnalysisFlowStatus.ANALYZING)
        assertThat(outboxEvents.findAll().map { it.aggregateId }).containsExactly(result.requestId)
    }

    /**
     * 거절의 근거는 **흐름 상태 하나**다. 전에는 「시작자가 아니다」가 하나 더 있었는데, 그래서
     * 분석이 실패한 회의를 시작자 말고는 아무도 다시 돌릴 수 없었다.
     */
    @Test
    fun `검토 가능한 노트의 재요청은 누가 하든 거절한다`() {
        val f = endedMeeting()
        val reviewable = fixtures.meetingAnalysis(f.note, f.userId)

        assertThatThrownBy { service(f.userId, f.noteId) }
            .isInstanceOf(MeetingAnalysisRequestConflictException::class.java)
        val peer = fixtures.addMember(f.workspace)
        assertThatThrownBy { service(requireNotNull(peer.id), f.noteId) }
            .isInstanceOf(MeetingAnalysisRequestConflictException::class.java)

        assertThat(requests.findLatestByNoteId(f.noteId)?.id).isEqualTo(reviewable.id)
        assertThat(outboxEvents.findAll()).isEmpty()
    }

    @Test
    fun `동시 재요청은 새 요청을 하나만 보관한다`() {
        val f = endedMeeting()
        fixtures.meetingAnalysis(f.note, f.userId, relations = MeetingRegionStatus.FAILED)

        val results = runConcurrently(
            { service(f.userId, f.noteId) },
            { service(f.userId, f.noteId) },
        )

        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        assertThat(results.mapNotNull { it.exceptionOrNull() })
            .allMatch { it is MeetingAnalysisRequestConflictException }
        assertThat(requests.findLatestByNoteId(f.noteId)?.id)
            .isEqualTo(results.single { it.isSuccess }.getOrThrow().requestId)
        assertThat(outboxEvents.findAll().map { it.aggregateId })
            .containsExactly(results.single { it.isSuccess }.getOrThrow().requestId)
    }

    private fun endedMeeting(): MemberWithNote {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        return f
    }
}
