package com.heymoa.transcription.application

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.note.application.event.NoteMeetingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.persistence.AudioObjectJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import java.time.Clock
import java.time.Instant
import ch.qos.logback.classic.Logger as LogbackLogger

@RecordApplicationEvents
class StartTranscriptionSessionServiceIT(
    private val service: StartTranscriptionSessionService,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val audioObjectJpaRepository: AudioObjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val fixtures: Fixtures,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    @Autowired
    private lateinit var applicationEvents: ApplicationEvents

    @Test
    fun `접근 가능한 노트에 READY 세션을 생성한다`() {
        val fixture = fixtures.memberWithNote()

        val result = service(command(fixture))

        assertThat(result.status).isEqualTo(TranscriptionSessionStatus.READY)
        assertThat(result.noteId).isEqualTo(fixture.note.id)
        assertThat(result.readyExpiresAt).isAfter(clock.instant())
    }

    @Test
    fun `활성 가능 세션이 있으면 새 세션을 거부한다`() {
        val fixture = fixtures.memberWithNote()
        service(command(fixture))

        assertThatThrownBy { service(command(fixture)) }
            .isInstanceOf(ActiveTranscriptionSessionException::class.java)
    }

    // 기동 복구가 사라진 자리를 여기가 대신한다. 서버가 죽어 남은 세션을 다음 시작이 걷는다.
    @Test
    fun `조각이 끊긴 지 오래된 세션은 걷고 새 세션을 연다`() {
        val fixture = fixtures.memberWithNote()
        val started = service(command(fixture))
        staleActive(started.sessionId, lastChunkAt = clock.instant().minusSeconds(600))
        val noteId = requireNotNull(fixture.note.id)
        val note = noteJpaRepository.findById(noteId).orElseThrow()
        note.seal(RecordingSeal.COMPLETE)
        noteJpaRepository.saveAndFlush(note)
        audioObjectJpaRepository.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = started.sessionId,
                objectSeq = 0,
                s3Key = "audio/stale-start.pcm",
                bytes = 32_000,
                checksum = "sha256:0",
                firstChunkSeq = 0,
                lastChunkSeq = 1,
                captureStartSamples = 0,
            ),
        )

        val result = service(command(fixture))

        assertThat(result.status).isEqualTo(TranscriptionSessionStatus.READY)
        assertThat(result.sessionId).isNotEqualTo(started.sessionId)
        val closed = requireNotNull(sessionJpaRepository.findById(started.sessionId).orElse(null))
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(closed.endReason).isEqualTo(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
        val reloaded = noteJpaRepository.findById(noteId).orElseThrow()
        assertThat(reloaded.recordingSeal).isEqualTo(RecordingSeal.TRUNCATED)
        assertThat(reloaded.audioRetained).isTrue()
        assertThat(reloaded.meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java).map { it.transcriptionSessionId })
            .containsExactly(started.sessionId)
    }

    // 위 갈래가 살아 있는 녹음까지 걷으면 정상 회의를 끊는다.
    @Test
    fun `조각이 최근에 온 세션은 여전히 거부한다`() {
        val fixture = fixtures.memberWithNote()
        val started = service(command(fixture))
        staleActive(started.sessionId, lastChunkAt = clock.instant().minusSeconds(5))

        assertThatThrownBy { service(command(fixture)) }
            .isInstanceOf(ActiveTranscriptionSessionException::class.java)
    }

    @Test
    fun `만료된 READY 세션을 중단하고 새 세션을 생성한다`() {
        val fixture = fixtures.memberWithNote()
        val expired = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                null,
                clock.instant().minusSeconds(1),
            ),
        )

        val created = service(command(fixture))

        val interrupted = sessionJpaRepository.findById(requireNotNull(expired.id)).orElseThrow()
        assertThat(interrupted.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(interrupted.endReason).isEqualTo(TranscriptionSessionEndReason.READY_TIMEOUT)
        assertThat(created.sessionId).isNotEqualTo(expired.id)
        val note = noteJpaRepository.findById(requireNotNull(fixture.note.id)).orElseThrow()
        assertThat(note.recordingSeal).isNull()
        assertThat(note.audioRetained).isFalse()
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java)).isEmpty()
    }

    @Test
    fun `종료된 회의의 노트에는 세션 생성을 거부한다`() {
        val fixture = fixtures.memberWithNote()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.endMeeting(clock.instant())
        noteJpaRepository.saveAndFlush(fixture.note)

        assertThatThrownBy { service(command(fixture)) }
            .isInstanceOf(MeetingAlreadyEndedException::class.java)
    }

    @Test
    fun `최초 호출자를 회의 시작자로 기록한다`() {
        val fixture = fixtures.memberWithNote()

        service(command(fixture))

        val note = noteJpaRepository.findById(requireNotNull(fixture.note.id)).orElseThrow()
        assertThat(note.meetingStartedById).isEqualTo(fixture.user.id)
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
        assertThat(applicationEvents.stream(NoteMeetingStartedEvent::class.java).map { it.noteId })
            .containsExactly(fixture.note.id)
    }

    @Test
    fun `중지된 회의에서 세션을 생성하면 회의를 재개한다`() {
        val fixture = fixtures.memberWithNote()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.pauseMeeting()
        noteJpaRepository.saveAndFlush(fixture.note)

        service(command(fixture))

        val note = noteJpaRepository.findById(requireNotNull(fixture.note.id)).orElseThrow()
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
    }

    /** 중지된 회의는 멤버 누구나 재개한다. 새 세션의 소유자는 그 사람이 된다 — 마이크가 그 사람 것이다. */
    @Test
    fun `시작자가 아닌 멤버도 중지된 회의를 재개한다`() {
        val fixture = fixtures.memberWithNote()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.pauseMeeting()
        noteJpaRepository.saveAndFlush(fixture.note)
        val other = fixtures.addMember(fixture.workspace, "참여자")

        val result =
            service(StartTranscriptionSessionCommand(requireNotNull(other.id), requireNotNull(fixture.note.id)))

        val created = sessionJpaRepository.findById(result.sessionId).orElseThrow()
        assertThat(created.startedByUserId).isEqualTo(requireNotNull(other.id))
        // 시작자 기록은 처음 시작한 사람 그대로다. 그것은 여전히 사실이다.
        assertThat(noteJpaRepository.findById(requireNotNull(fixture.note.id)).orElseThrow().meetingStartedById)
            .isEqualTo(requireNotNull(fixture.user.id))
    }

    /**
     * **거절의 말이 바뀌었다.** 전에는 「당신은 시작자가 아니다」였는데, 그것은 남이 녹음을
     * 시작했다는 사실을 권한 문제로 번역한 것이었다. 사용자에게 사실인 말은 「이미 녹음 중」이다.
     */
    @Test
    fun `열린 세션이 있으면 누가 눌러도 이미 녹음 중으로 거부한다`() {
        val fixture = fixtures.memberWithNote()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        noteJpaRepository.saveAndFlush(fixture.note)
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            requireNotNull(fixture.user.id),
            clock.instant().plusSeconds(60),
        ).also { it.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT) }
        sessionJpaRepository.saveAndFlush(session)
        val other = fixtures.addMember(fixture.workspace, "참여자")

        assertThatThrownBy {
            service(StartTranscriptionSessionCommand(requireNotNull(other.id), requireNotNull(fixture.note.id)))
        }.isInstanceOf(ActiveTranscriptionSessionException::class.java)
    }

    @Test
    fun `동시 생성 요청은 하나만 성공한다`() {
        val fixture = fixtures.memberWithNote()
        val create = { service(command(fixture)) }

        val results = runConcurrently(create, create)

        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        assertThat(results.count { it.exceptionOrNull() is ActiveTranscriptionSessionException }).isEqualTo(1)
        assertThat(
            sessionJpaRepository.findAll().count {
                it.status == TranscriptionSessionStatus.READY
            },
        ).isEqualTo(1)
    }

    /**
     * **ERROR 한 줄이 곧 Slack 알람이다.** 열린 세션 유일 제약은 정상 경합이라 알람이 아니어야 한다.
     *
     * Hibernate 6 은 이것을 ERROR 로 찍어 사람을 불렀고, Hibernate 7 은 WARN 으로 내린다.
     * 그래서 로거를 끌 이유가 없다 — 끄면 제약 이름이 적힌 유일한 줄을 prod 에서 잃는다.
     * 이 검사가 깨지면 그 전제가 바뀐 것이니 로거를 끄기 전에 여기부터 본다.
     */
    @Test
    fun `열린 세션 제약 위반은 Hibernate ERROR 를 내지 않는다`() {
        val fixture = fixtures.memberWithNote()
        service(command(fixture))
        val root = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as LogbackLogger
        val appender = ListAppender<ILoggingEvent>()
        appender.start()
        root.addAppender(appender)
        try {
            val duplicate = TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                null,
                clock.instant().plusSeconds(60),
            )

            assertThatThrownBy { sessionJpaRepository.saveAndFlush(duplicate) }
                .isInstanceOf(DataIntegrityViolationException::class.java)

            assertThat(appender.list.filter { it.loggerName.startsWith("org.hibernate") })
                .isNotEmpty()
                .allMatch { it.level != Level.ERROR }
        } finally {
            root.detachAppender(appender)
        }
    }

    private fun staleActive(sessionId: String, lastChunkAt: Instant) {
        val session = requireNotNull(sessionJpaRepository.findById(sessionId).orElse(null))
        session.activate(lastChunkAt, noteOffsetMs = 0, sampleRate = 16_000, channelCount = 1)
        session.touchChunk(lastChunkAt)
        sessionJpaRepository.saveAndFlush(session)
    }

    private fun command(fixture: MemberWithNote): StartTranscriptionSessionCommand = StartTranscriptionSessionCommand(
        requireNotNull(fixture.user.id),
        requireNotNull(fixture.note.id),
    )
}
