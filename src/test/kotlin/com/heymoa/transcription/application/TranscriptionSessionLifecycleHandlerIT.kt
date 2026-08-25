package com.heymoa.transcription.application

import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock

class TranscriptionSessionLifecycleHandlerIT(
    private val handler: TranscriptionSessionLifecycleHandler,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val fixtures: Fixtures,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    @Test
    fun `이미 종료된 회의의 READY 세션은 활성화를 거부한다`() {
        val fixture = saveFixture()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.endMeetingBy(requireNotNull(fixture.user.id), clock.instant())
        noteJpaRepository.saveAndFlush(fixture.note)
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(requireNotNull(fixture.note.id), clock.instant().plusSeconds(60)),
        )

        assertThatThrownBy {
            handler.activate(requireNotNull(fixture.user.id), requireNotNull(session.id))
        }.isInstanceOf(TranscriptionSessionNotActiveException::class.java)

        val untouched = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
        assertThat(untouched.status).isEqualTo(TranscriptionSessionStatus.READY)
    }

    @Test
    fun `ACTIVE 세션을 완료하면 회의를 중지한다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note)

        handler.complete(requireNotNull(session.id))

        assertThat(findNote(fixture.note).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.COMPLETED)
    }

    @Test
    fun `ACTIVE 세션을 중단하면 회의를 중지한다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note)

        handler.interrupt(requireNotNull(session.id), TranscriptionSessionEndReason.CLIENT_DISCONNECTED)

        assertThat(findNote(fixture.note).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
    }

    @Test
    fun `만료된 READY 세션의 활성화를 거부하고 회의를 중지한다`() {
        val fixture = saveStartedFixture()
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(requireNotNull(fixture.note.id), clock.instant()),
        )

        assertThatThrownBy {
            handler.activate(requireNotNull(fixture.user.id), requireNotNull(session.id))
        }.isInstanceOf(TranscriptionSessionNotActiveException::class.java)

        assertThat(findNote(fixture.note).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
    }

    @Test
    fun `끝난 세션의 늦은 완료 콜백은 재개한 회의를 중지하지 않는다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note).also {
            it.complete(clock.instant())
            sessionJpaRepository.saveAndFlush(it)
        }
        fixture.note.pauseMeeting()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        noteJpaRepository.saveAndFlush(fixture.note)

        handler.complete(requireNotNull(session.id))

        assertThat(findNote(fixture.note).meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.COMPLETED)
    }

    @Test
    fun `종료된 회의의 늦은 중단 콜백은 세션과 회의를 변경하지 않는다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note)
        fixture.note.endMeetingBy(requireNotNull(fixture.user.id), clock.instant())
        noteJpaRepository.saveAndFlush(fixture.note)

        handler.interrupt(requireNotNull(session.id), TranscriptionSessionEndReason.INTERNAL_ERROR)

        assertThat(findNote(fixture.note).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.ACTIVE)
    }

    private fun saveFixture() = fixtures.memberWithNote()

    private fun saveStartedFixture(): MemberWithNote = saveFixture().also {
        it.note.startMeetingBy(requireNotNull(it.user.id))
        noteJpaRepository.saveAndFlush(it.note)
    }

    private fun saveActiveSession(note: Note): TranscriptionSession {
        val session = TranscriptionSession.create(requireNotNull(note.id), clock.instant().plusSeconds(60))
        session.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        return sessionJpaRepository.saveAndFlush(session)
    }

    private fun findNote(note: Note): Note = noteJpaRepository.findById(requireNotNull(note.id)).orElseThrow()

    private fun findSession(session: TranscriptionSession): TranscriptionSession =
        sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
}
