package com.heymoa.agentcontext.application

import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration

class GetInternalTranscriptUpdatesServiceIT(
    private val service: GetInternalTranscriptUpdatesService,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val segmentJpaRepository: TranscriptSegmentJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val fixtures: Fixtures,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    @Test
    fun `ACTIVE 세션이 있는 진행 중 회의를 최대 sequence와 함께 반환한다`() {
        val fixture = startMeetingWithActiveSession()
        saveSegment(fixture, sequence = 1)
        saveSegment(fixture, sequence = 2)

        val updates = service()

        val update = updates.single { it.noteId == fixture.noteId }
        assertThat(update.maxSequence).isEqualTo(2)
        assertThat(update.meetingEnded).isFalse()
    }

    @Test
    fun `확정 발화가 없는 진행 중 회의의 최대 sequence는 0이다`() {
        val fixture = startMeetingWithActiveSession()

        val update = service().single { it.noteId == fixture.noteId }

        assertThat(update.maxSequence).isZero()
    }

    @Test
    fun `만료된 READY 세션만 있는 노트는 IN_PROGRESS여도 제외한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(fixture.noteId, clock.instant().minusSeconds(60)),
        )

        assertThat(service().map { it.noteId }).doesNotContain(fixture.noteId)
    }

    @Test
    fun `미만료 READY 세션이 있는 노트는 포함한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(fixture.noteId, clock.instant().plusSeconds(60)),
        )

        assertThat(service().map { it.noteId }).contains(fixture.noteId)
    }

    @Test
    fun `PAUSED 회의는 제외한다`() {
        val fixture = startMeetingWithActiveSession()
        mutateNote(fixture) { it.pauseMeeting() }

        assertThat(service().map { it.noteId }).doesNotContain(fixture.noteId)
    }

    @Test
    fun `최근에 종료한 회의는 경계와 함께 반환한다`() {
        val fixture = startMeetingWithActiveSession()
        saveSegment(fixture, sequence = 1)
        mutateNote(fixture) { it.endMeetingBy(fixture.userId, clock.instant()) }

        val update = service().single { it.noteId == fixture.noteId }

        assertThat(update.meetingEnded).isTrue()
        assertThat(update.maxSequence).isEqualTo(1)
    }

    @Test
    fun `창보다 오래전에 종료한 회의는 제외한다`() {
        val fixture = startMeetingWithActiveSession()
        mutateNote(fixture) {
            it.endMeetingBy(fixture.userId, clock.instant().minus(Duration.ofDays(1)))
        }

        assertThat(service().map { it.noteId }).doesNotContain(fixture.noteId)
    }

    @Test
    fun `회의를 시작하지 않은 노트는 제외한다`() {
        val fixture = fixtures.memberWithNote()

        assertThat(service().map { it.noteId }).doesNotContain(fixture.noteId)
    }

    private fun startMeetingWithActiveSession(): MemberWithNote {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val session = TranscriptionSession.create(fixture.noteId, clock.instant().plusSeconds(60))
        session.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        sessionJpaRepository.saveAndFlush(session)
        return fixture
    }

    private fun startMeeting(fixture: MemberWithNote) = mutateNote(fixture) { it.startMeetingBy(fixture.userId) }

    private fun mutateNote(fixture: MemberWithNote, block: (Note) -> Unit) {
        val note = noteJpaRepository.findById(fixture.noteId).orElseThrow()
        block(note)
        noteJpaRepository.saveAndFlush(note)
    }

    private fun saveSegment(fixture: MemberWithNote, sequence: Long) {
        val session = sessionJpaRepository.findAll().first { it.noteId == fixture.noteId }
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(
                requireNotNull(session.id),
                fixture.noteId,
                sequence,
                "확정 발화 $sequence",
                startedAtMs = sequence * 1_000,
                endedAtMs = sequence * 1_000 + 500,
            ),
        )
    }
}
