package com.heymoa.note.application

import com.heymoa.agentdelegation.application.AgentMeetingQueryDao
import com.heymoa.analysis.application.EndedMeetingQueryDao
import com.heymoa.analysis.application.MeetingAnalysisInputWatchRepository
import com.heymoa.analysis.application.ReadMeetingAnalysisSourceHandler
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

class NoteBusinessTimeIT(
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val get: GetNoteService,
    private val list: GetNotesService,
    private val prior: EndedMeetingQueryDao,
    private val source: ReadMeetingAnalysisSourceHandler,
    private val watch: MeetingAnalysisInputWatchRepository,
    private val agentMeetings: AgentMeetingQueryDao,
) : AbstractIntegrationTest() {
    @Test
    fun `업무 시각으로 정렬하고 분석하되 복구는 실제 종료 시각으로 찾는다`() {
        val f = fixtures.memberWithNote()
        val actual = Instant.now().truncatedTo(ChronoUnit.MICROS).minusSeconds(600)
        val older = Instant.parse("2026-11-02T01:00:00.123456Z")
        val newer = older.plusSeconds(172800)
        fun end(note: com.heymoa.note.domain.Note, at: Instant): com.heymoa.note.domain.Note {
            val id = requireNotNull(note.id)
            assertThat(notes.setBusinessTimeIfNotStarted(id, at)).isTrue()
            return notes.save(
                requireNotNull(notes.findById(id)).apply {
                    startMeetingBy(f.userId)
                    markMeetingStartedAt(actual)
                    endMeeting(actual.plusSeconds(500))
                },
            )
        }
        val first = end(f.note, newer)
        val second = end(fixtures.note(f.project, "고객 의견"), older)
        val secondId = requireNotNull(second.id)
        val firstId = requireNotNull(first.id)
        assertThat(notes.findById(firstId)?.meetingStartedAt).isEqualTo(actual)
        assertThat(notes.findById(firstId)?.meetingEndedAt).isEqualTo(actual.plusSeconds(500))
        assertThat(get(f.userId, firstId).meetingStartedAt).isEqualTo(newer)
        assertThat(get(f.userId, firstId).meetingEndedAt).isEqualTo(newer.plusSeconds(500))
        assertThat(list(f.userId, f.projectId).notes.map { it.noteId }).containsExactly(firstId, secondId)
        assertThat(list(f.userId, f.projectId, limit = 1).notes.single().meetingStartedAt).isEqualTo(newer)
        assertThat(prior.findBefore(firstId, 10).map { it.noteId }).containsExactly(secondId)
        assertThat(source(f.userId, firstId).meetingEndedAt).isEqualTo(newer.plusSeconds(500))
        val agentPage = agentMeetings.findMeetings(f.projectId, 1, null, null)
        assertThat(agentPage.single().meetingId).isEqualTo(firstId)
        assertThat(agentPage.single().startedAt).isEqualTo(newer)
        assertThat(agentPage.single().endedAt).isEqualTo(newer.plusSeconds(500))
        assertThat(agentMeetings.findMeetings(f.projectId, 1, newer, firstId).single().meetingId).isEqualTo(secondId)
        assertThat(
            watch.findUnrequestedEnded(actual.minusSeconds(1), actual.plusSeconds(1000), null, 10)
                .map { it.noteId },
        ).contains(firstId, secondId)
    }

    @Test
    fun `업무 날짜 지정 전 스냅샷을 저장해도 날짜를 지우지 않고 시작 뒤에는 CAS를 거절한다`() {
        val f = fixtures.memberWithNote()
        val business = Instant.parse("2026-11-02T01:00:00.123456Z")
        val stale = f.note
        assertThat(stale.businessStartedAt).isNull()
        assertThat(notes.setBusinessTimeIfNotStarted(f.noteId, business)).isTrue()
        stale.updateTitle("수정 제목")
        notes.save(stale)
        assertThat(notes.findById(f.noteId)?.businessStartedAt).isEqualTo(business)
        val current = requireNotNull(notes.findById(f.noteId))
        current.startMeetingBy(f.userId)
        notes.save(current)
        assertThat(notes.setBusinessTimeIfNotStarted(f.noteId, business.minusSeconds(86400))).isFalse()
        assertThat(notes.findById(f.noteId)?.businessStartedAt).isEqualTo(business)
    }

    @Test
    fun `시작 전 상태여도 전사 세션이나 분석 요청이 있으면 날짜 지정을 거절한다`() {
        val sessionNote = fixtures.memberWithNote()
        val requestNote = fixtures.memberWithNote()
        val business = Instant.parse("2026-11-02T01:00:00Z")
        fixtures.session(sessionNote.noteId)
        fixtures.meetingAnalysis(requestNote.note, requestNote.userId)
        assertThat(notes.setBusinessTimeIfNotStarted(sessionNote.noteId, business)).isFalse()
        assertThat(notes.setBusinessTimeIfNotStarted(requestNote.noteId, business)).isFalse()
        assertThat(notes.findById(sessionNote.noteId)?.businessStartedAt).isNull()
        assertThat(notes.findById(requestNote.noteId)?.businessStartedAt).isNull()
    }
}
