package com.heymoa.transcription.application

import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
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
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock

@RecordApplicationEvents
class TranscriptionSessionLifecycleHandlerIT(
    private val handler: TranscriptionSessionLifecycleHandler,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val fixtures: Fixtures,
    private val clock: Clock,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Autowired
    private lateinit var applicationEvents: ApplicationEvents

    @Test
    fun `오디오 전송 전 조회는 닫힌 세션을 첫 조각에서 감지한다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note)
        val sessionId = requireNotNull(session.id)
        assertThat(handler.isActive(sessionId)).isTrue()

        session.interrupt(TranscriptionSessionEndReason.MEETING_ENDED, clock.instant())
        sessionJpaRepository.saveAndFlush(session)

        assertThat(handler.isActive(sessionId)).isFalse()
    }

    @Test
    fun `옛 서버가 시작한 세션 뒤 재개하면 최초 시각을 복구하고 이벤트에 누적 길이를 싣는다`() {
        val fixture = saveStartedFixture()
        val firstStartedAt = clock.instant().minusSeconds(20)
        val first = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            requireNotNull(fixture.user.id),
            clock.instant().plusSeconds(60),
        ).also {
            it.activate(firstStartedAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
            it.complete(firstStartedAt.plusSeconds(10))
        }
        sessionJpaRepository.saveAndFlush(first)
        val persistedFirstStartedAt = sessionJpaRepository.findById(requireNotNull(first.id)).orElseThrow().startedAt
        val next = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                requireNotNull(fixture.user.id),
                clock.instant().plusSeconds(60),
            ),
        )

        handler.activate(requireNotNull(fixture.user.id), requireNotNull(next.id))
        val started = applicationEvents.stream(NoteRecordingStartedEvent::class.java).findFirst().orElseThrow()
        assertThat(started.meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
        // 옛 서버가 만든 첫 세션에는 note.meetingStartedAt 이 없다. 재개 시 세션의 첫 시각을 복구한다.
        assertThat(started.meetingStartedAt).isEqualTo(persistedFirstStartedAt)
        assertThat(findNote(fixture.note).meetingStartedAt).isEqualTo(persistedFirstStartedAt)
        assertThat(started.activeSessionStartedAt).isNotNull()
        assertThat(started.recordedDurationMs).isEqualTo(10_000)

        handler.complete(requireNotNull(next.id))
        val stopped = applicationEvents.stream(NoteRecordingStoppedEvent::class.java).findFirst().orElseThrow()
        assertThat(stopped.meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(stopped.meetingStartedAt).isEqualTo(started.meetingStartedAt)
        assertThat(stopped.activeSessionStartedAt).isNull()
        assertThat(stopped.recordedDurationMs).isGreaterThanOrEqualTo(10_000)
    }

    @Test
    fun `만료된 READY 활성화는 중지 이벤트를 발행한다`() {
        val fixture = saveStartedFixture()
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                requireNotNull(fixture.user.id),
                clock.instant(),
            ),
        )

        assertThatThrownBy { handler.activate(requireNotNull(fixture.user.id), requireNotNull(session.id)) }
            .isInstanceOf(TranscriptionSessionNotActiveException::class.java)

        val stopped = applicationEvents.stream(NoteRecordingStoppedEvent::class.java).findFirst().orElseThrow()
        assertThat(stopped.transcriptionSessionId).isEqualTo(session.id)
        assertThat(stopped.meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(stopped.activeSessionStartedAt).isNull()
    }

    @Test
    fun `이미 종료된 회의의 READY 세션은 활성화를 거부한다`() {
        val fixture = fixtures.memberWithNote()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.endMeeting(clock.instant())
        noteJpaRepository.saveAndFlush(fixture.note)
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                requireNotNull(fixture.user.id),
                clock.instant().plusSeconds(60),
            ),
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
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                requireNotNull(fixture.user.id),
                clock.instant(),
            ),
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
        fixture.note.endMeeting(clock.instant())
        noteJpaRepository.saveAndFlush(fixture.note)

        handler.interrupt(requireNotNull(session.id), TranscriptionSessionEndReason.INTERNAL_ERROR)

        assertThat(findNote(fixture.note).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.ACTIVE)
    }

    /**
     * 회의 잠금에서 기다리는 동안 세션이 끝날 수 있다. 잠근 뒤 보는 세션이 **잠그기 전
     * 스냅샷**이면 이미 끝난 세션을 다시 끝내거나, 스냅샷의 옛 상태로 덮어 되살린다.
     */
    @Test
    fun `잠그기 전에 완료된 세션을 늦은 중단이 덮지 않는다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note)

        commitBehind(
            transactionManager,
            held = { lockNoteThenSession(fixture.note, session).complete(clock.instant()) },
            blocked = {
                handler.interrupt(requireNotNull(session.id), TranscriptionSessionEndReason.CLIENT_DISCONNECTED)
            },
        )

        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.COMPLETED)
        assertThat(findSession(session).endReason).isNull()
    }

    @Test
    fun `잠그기 전에 중단된 세션을 늦은 완료가 덮지 않는다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note)

        commitBehind(
            transactionManager,
            held = {
                lockNoteThenSession(fixture.note, session)
                    .interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, clock.instant())
            },
            blocked = { handler.complete(requireNotNull(session.id)) },
        )

        assertThat(findSession(session).status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
    }

    @Test
    fun `잠그기 전에 중단된 세션을 봉인이 되살리지 않는다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note)

        commitBehind(
            transactionManager,
            held = {
                lockNoteThenSession(fixture.note, session)
                    .interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, clock.instant())
            },
            blocked = { handler.sealAudio(requireNotNull(session.id), 16_000, 16_000, 3, RecordingSeal.COMPLETE) },
        )

        val sealed = findSession(session)
        assertThat(sealed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(sealed.audioSamples).isEqualTo(16_000)
    }

    /** 조각 시각 갱신은 잠그지 않고 읽는다. 그 읽기와 쓰기 사이에 워치독이 닫으면 닫힌 세션이 되살아난다. */
    @Test
    fun `중단 커밋 전에 읽은 조각 시각 갱신이 닫힌 세션을 되살리지 않는다`() {
        val fixture = saveStartedFixture()
        val session = saveActiveSession(fixture.note)

        commitBehind(
            transactionManager,
            held = {
                lockNoteThenSession(fixture.note, session)
                    .interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT, clock.instant())
            },
            blocked = { handler.touchChunk(requireNotNull(session.id)) },
        )

        val closed = findSession(session)
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(closed.endedAt).isNotNull()
    }

    private fun lockNoteThenSession(note: Note, session: TranscriptionSession): TranscriptionSession {
        noteJpaRepository.findByIdForUpdate(requireNotNull(note.id))
        return requireNotNull(sessionJpaRepository.findByIdForUpdate(requireNotNull(session.id)))
    }

    private fun saveStartedFixture(): MemberWithNote = fixtures.memberWithNote().also {
        it.note.startMeetingBy(requireNotNull(it.user.id))
        noteJpaRepository.saveAndFlush(it.note)
    }

    private fun saveActiveSession(note: Note, ownerId: String? = null): TranscriptionSession {
        val session =
            TranscriptionSession.create(requireNotNull(note.id), ownerId, clock.instant().plusSeconds(60))
        session.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        return sessionJpaRepository.saveAndFlush(session)
    }

    private fun findNote(note: Note): Note = noteJpaRepository.findById(requireNotNull(note.id)).orElseThrow()

    private fun findSession(session: TranscriptionSession): TranscriptionSession =
        sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
}
