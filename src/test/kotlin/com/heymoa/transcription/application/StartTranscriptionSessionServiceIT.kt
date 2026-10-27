package com.heymoa.transcription.application

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteMeetingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.shared.application.exception.MeetingAlreadyEndedException
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.NoteStore
import com.heymoa.support.fixture.TranscriptAudioObjectStore
import com.heymoa.support.fixture.TranscriptSegmentStore
import com.heymoa.support.fixture.TranscriptionSessionStore
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.application.exception.RecorderDisconnectedException
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.user.application.ChangeUserLanguageService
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
    private val changeLanguage: ChangeUserLanguageService,
    private val notes: NoteRepository,
    private val sessionJpaRepository: TranscriptionSessionStore,
    private val audioObjectJpaRepository: TranscriptAudioObjectStore,
    private val segmentJpaRepository: TranscriptSegmentStore,
    private val noteStore: NoteStore,
    private val fixtures: Fixtures,
    private val clock: Clock,
    private val jdbcTemplate: org.springframework.jdbc.core.JdbcTemplate,
) : AbstractIntegrationTest() {
    @Autowired
    private lateinit var applicationEvents: ApplicationEvents

    @Test
    fun `접근 가능한 노트에 READY 세션을 생성한다`() {
        val fixture = fixtures.memberWithNote()

        val started = service(command(fixture))
        val result = started.session

        assertThat(started.created).isTrue()
        assertThat(result.status).isEqualTo(TranscriptionSessionStatus.READY)
        assertThat(result.noteId).isEqualTo(fixture.note.id)
        assertThat(result.readyExpiresAt).isAfter(clock.instant())
    }

    @Test
    fun `회의 시작 때의 계정 언어를 저장하고 설정 변경 뒤 재사용해도 바뀌지 않습니다`() {
        val f = fixtures.memberWithNote()
        changeLanguage(f.userId, Language.EN)
        service(command(f))
        assertThat(notes.findById(f.noteId)?.language).isEqualTo(Language.EN)

        changeLanguage(f.userId, Language.KO)
        service(command(f))
        assertThat(notes.findById(f.noteId)?.language).isEqualTo(Language.EN)
    }

    @Test
    fun `미설정 사용자가 회의를 시작하면 언어는 비어 있습니다`() {
        val f = fixtures.memberWithNote()
        service(command(f))
        assertThat(notes.findById(f.noteId)?.language).isNull()
    }

    @Test
    fun `다른 언어를 고른 멤버가 회의를 재개해도 최초 언어와 NULL을 보존합니다`() {
        for (language in listOf(Language.EN, null)) {
            val f = fixtures.memberWithNote()
            val note = requireNotNull(notes.findById(f.noteId))
            note.startMeetingBy(f.userId, language)
            note.pauseMeeting()
            notes.save(note)
            val other = requireNotNull(fixtures.addMember(f.workspace, "참여자").id)
            changeLanguage(other, Language.KO)

            service(StartTranscriptionSessionCommand(other, f.noteId))

            assertThat(notes.findById(f.noteId)?.language).isEqualTo(language)
        }
    }

    private fun firstRecordingAt(userId: String): java.time.Instant? = jdbcTemplate.queryForObject(
        "select first_recording_at from users where id = ?",
        java.sql.Timestamp::class.java,
        userId,
    )?.toInstant()

    @Test
    fun `사용자의 첫 세션 생성만 첫 녹음이고 표식이 남는다`() {
        val fixture = fixtures.memberWithNote()
        val userId = requireNotNull(fixture.user.id)
        assertThat(firstRecordingAt(userId)).isNull()

        val first = service(command(fixture))
        assertThat(first.firstRecording).isTrue()
        assertThat(firstRecordingAt(userId)).isNotNull()

        // 열린 세션 재사용(200)은 새로 만든 것이 없다
        assertThat(service(command(fixture)).firstRecording).isFalse()

        // 다른 노트에서 새로 시작해도 이미 센 사용자다
        val other = fixtures.note(fixture.project)
        val second = service(StartTranscriptionSessionCommand(userId, requireNotNull(other.id), null))
        assertThat(second.created).isTrue()
        assertThat(second.firstRecording).isFalse()
    }

    @Test
    fun `세션 생성이 거절되면 첫 녹음 표식도 남지 않는다`() {
        val fixture = fixtures.memberWithNote()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.endMeeting(clock.instant())
        noteStore.saveAndFlush(fixture.note)

        assertThatThrownBy { service(command(fixture)) }.isInstanceOf(MeetingAlreadyEndedException::class.java)

        assertThat(firstRecordingAt(requireNotNull(fixture.user.id))).isNull()
    }

    @Test
    fun `두 노트에서 동시에 시작해도 첫 녹음은 정확히 한 번이다`() {
        val fixture = fixtures.memberWithNote()
        val userId = requireNotNull(fixture.user.id)
        val other = fixtures.note(fixture.project)

        val results = runConcurrently(
            { service(command(fixture)) },
            { service(StartTranscriptionSessionCommand(userId, requireNotNull(other.id), null)) },
        )

        assertThat(results).allMatch { it.isSuccess }
        assertThat(results.count { it.getOrThrow().firstRecording }).isEqualTo(1)
        assertThat(results.count { it.getOrThrow().created }).isEqualTo(2)
    }

    @Test
    fun `같은 사용자가 다시 시작하면 열린 READY 세션을 그대로 돌려준다`() {
        val fixture = fixtures.memberWithNote()
        val first = service(command(fixture)).session

        val again = service(command(fixture))

        assertThat(again.created).isFalse()
        assertThat(again.session.sessionId).isEqualTo(first.sessionId)
    }

    /**
     * 시작은 늘 **새 캡처 시계**다(새 AudioContext, 조각 번호 0). 옛 세션에 이어 붙이면 번호가 이미 확정된 것
     * 아래라 버려지고, 캡처 좌표가 옛 소리와 겹쳐 합본이 섞인다. 끊긴 녹음을 잇는 길은 부착(STOMP)뿐이다.
     */
    @Test
    fun `같은 사용자의 ACTIVE 세션은 리스가 식었으면 봉인해 닫고 새 세션을 연다`() {
        val fixture = fixtures.memberWithNote()
        val first = service(command(fixture)).session
        activeWithLease(first.sessionId, attachedAt = clock.instant().minusSeconds(20))

        val again = service(command(fixture))

        assertThat(again.created).isTrue()
        assertThat(again.session.sessionId).isNotEqualTo(first.sessionId)
        assertThat(again.session.status).isEqualTo(TranscriptionSessionStatus.READY)
        val closed = requireNotNull(sessionJpaRepository.findById(first.sessionId).orElse(null))
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(closed.endReason).isEqualTo(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
    }

    @Test
    fun `같은 사용자의 ACTIVE 세션이 아직 리스를 쥐고 있으면 녹음 중이라 거절한다`() {
        val fixture = fixtures.memberWithNote()
        val first = service(command(fixture)).session
        activeWithLease(first.sessionId, attachedAt = clock.instant())

        assertThatThrownBy { service(command(fixture)) }
            .isInstanceOf(ActiveTranscriptionSessionException::class.java)
        assertThat(sessionJpaRepository.findById(first.sessionId).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.ACTIVE)
    }

    /** 롤링 배포에서 옛 서버는 `last_chunk_at` 만 민다. 리스만 보면 옛 서버의 정상 녹음을 끊는다 (codex 적대적 리뷰 2차 P1) */
    @Test
    fun `같은 사용자라도 옛 서버가 조각 시각을 밀고 있으면 녹음 중이라 거절한다`() {
        val fixture = fixtures.memberWithNote()
        val first = service(command(fixture)).session
        val session = requireNotNull(sessionJpaRepository.findById(first.sessionId).orElse(null))
        session.activate(clock.instant().minusSeconds(600), noteOffsetMs = 0, sampleRate = 16_000, channelCount = 1)
        sessionJpaRepository.saveAndFlush(session)
        jdbcTemplate.update(
            "update transcription_sessions set last_chunk_at = ? where id = ?",
            java.sql.Timestamp.from(clock.instant().minusSeconds(10)),
            first.sessionId,
        )

        assertThatThrownBy { service(command(fixture)) }
            .isInstanceOf(ActiveTranscriptionSessionException::class.java)
        assertThat(sessionJpaRepository.findById(first.sessionId).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.ACTIVE)
    }

    /**
     * D-16. detach 는 리스를 지우지 않는다. 새로고침한 탭이 다시 시작하면 제 옛 세션의 리스가 아직 살아 있어
     * 10~15초 동안 409 가 난다. 같은 탭이 연 세션이면 그 탭이 떠났다는 뜻이라 곧바로 닫는다.
     */
    @Test
    fun `같은 탭이 다시 시작하면 리스가 살아 있어도 옛 세션을 닫고 새로 연다`() {
        val fixture = fixtures.memberWithNote()
        val first = service(command(fixture)).session
        activeWithLease(first.sessionId, attachedAt = clock.instant(), clientInstanceId = "tab-a")

        val again = service(command(fixture, clientInstanceId = "tab-a"))

        assertThat(again.created).isTrue()
        assertThat(again.session.sessionId).isNotEqualTo(first.sessionId)
        val closed = sessionJpaRepository.findById(first.sessionId).orElseThrow()
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(closed.endReason).isEqualTo(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
    }

    @Test
    fun `다른 탭이 리스를 쥐고 있으면 녹음 중이라 거절한다`() {
        val fixture = fixtures.memberWithNote()
        val first = service(command(fixture)).session
        activeWithLease(first.sessionId, attachedAt = clock.instant(), clientInstanceId = "tab-a")

        assertThatThrownBy { service(command(fixture, clientInstanceId = "tab-b")) }
            .isInstanceOf(ActiveTranscriptionSessionException::class.java)
        assertThat(sessionJpaRepository.findById(first.sessionId).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.ACTIVE)
    }

    // 기동 복구가 사라진 자리를 여기가 대신한다. 서버가 죽어 남은 세션을 다음 시작이 걷는다.
    @Test
    fun `다른 사람의 버려진 세션은 걷고 새 세션을 연다`() {
        val fixture = fixtures.memberWithNote()
        val started = service(command(fixture)).session
        activeWithLease(started.sessionId, attachedAt = clock.instant().minusSeconds(600))
        val noteId = requireNotNull(fixture.note.id)
        val note = noteStore.findById(noteId).orElseThrow()
        note.seal(RecordingSeal.COMPLETE)
        noteStore.saveAndFlush(note)
        audioObjectJpaRepository.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = started.sessionId,
                objectSeq = 0,
                epoch = 1,
                s3Key = "audio/stale-start.pcm",
                bytes = 32_000,
                checksum = "sha256:0",
                firstChunkSeq = 0,
                lastChunkSeq = 1,
                captureStartSamples = 0,
            ),
        )

        val result = service(otherCommand(fixture)).session

        assertThat(result.status).isEqualTo(TranscriptionSessionStatus.READY)
        assertThat(result.sessionId).isNotEqualTo(started.sessionId)
        val closed = requireNotNull(sessionJpaRepository.findById(started.sessionId).orElse(null))
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(closed.endReason).isEqualTo(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
        val reloaded = noteStore.findById(noteId).orElseThrow()
        assertThat(reloaded.recordingSeal).isEqualTo(RecordingSeal.TRUNCATED)
        assertThat(reloaded.audioRetained).isTrue()
        assertThat(reloaded.meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java).map { it.transcriptionSessionId })
            .containsExactly(started.sessionId)
    }

    /**
     * **SIGKILL 뒤 브라우저가 다시 시작하는 길이 여기다** — 워치독보다 먼저 온다. 봉인이 비어 있으면
     * 다음 세션의 원점이 벽시계(시작 → 지금)라 죽은 시간이 회의 축에 소리 없이 끼어든다.
     */
    @Test
    fun `봉인 못 하고 죽은 세션을 걷을 때 남은 소리와 발화로 봉인한다`() {
        val fixture = fixtures.memberWithNote()
        val started = service(command(fixture)).session
        activeWithLease(started.sessionId, attachedAt = clock.instant().minusSeconds(600))
        audioObjectJpaRepository.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = started.sessionId,
                objectSeq = 0,
                epoch = 1,
                s3Key = "audio/killed-start.pcm",
                bytes = 1_600_000,
                checksum = "sha256:0",
                firstChunkSeq = 0,
                lastChunkSeq = 499,
                captureStartSamples = 1_000_000,
            ),
        )
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(started.sessionId, requireNotNull(fixture.note.id), 1, "마지막", 55_000, 58_000),
        )

        service(otherCommand(fixture))

        val closed = sessionJpaRepository.findById(started.sessionId).orElseThrow()
        assertThat(closed.audioSamples).isEqualTo(800_000)
        assertThat(closed.captureSpanSamples).isEqualTo(928_000)
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java).map { it.recordedDurationMs })
            .containsExactly(58_000L)
    }

    /**
     * 위 갈래가 살아 있는 녹음까지 걷으면 녹음자 기기의 밀린 소리를 버린다. 그래도 「녹음 중」은 사실이 아니다 —
     * 녹음자 기기가 끊겨 있고 워치독이 곧 닫는다. 화면이 그렇게 말하게 사유를 가른다.
     */
    @Test
    fun `다른 사람의 세션이 리스가 식었지만 재개 창 안이면 녹음자 기기가 끊겼다고 거부한다`() {
        val fixture = fixtures.memberWithNote()
        val started = service(command(fixture)).session
        activeWithLease(started.sessionId, attachedAt = clock.instant().minusSeconds(30))

        assertThatThrownBy { service(otherCommand(fixture)) }
            .isInstanceOf(RecorderDisconnectedException::class.java)
    }

    @Test
    fun `다른 사람의 세션이 리스를 쥐고 있으면 녹음 중이라 거부한다`() {
        val fixture = fixtures.memberWithNote()
        val started = service(command(fixture)).session
        activeWithLease(started.sessionId, attachedAt = clock.instant())

        assertThatThrownBy { service(otherCommand(fixture)) }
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

        val created = service(command(fixture)).session

        val interrupted = sessionJpaRepository.findById(requireNotNull(expired.id)).orElseThrow()
        assertThat(interrupted.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(interrupted.endReason).isEqualTo(TranscriptionSessionEndReason.READY_TIMEOUT)
        assertThat(created.sessionId).isNotEqualTo(expired.id)
        val note = noteStore.findById(requireNotNull(fixture.note.id)).orElseThrow()
        assertThat(note.recordingSeal).isNull()
        assertThat(note.audioRetained).isFalse()
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java)).isEmpty()
    }

    @Test
    fun `종료된 회의의 노트에는 세션 생성을 거부한다`() {
        val fixture = fixtures.memberWithNote()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.endMeeting(clock.instant())
        noteStore.saveAndFlush(fixture.note)

        assertThatThrownBy { service(command(fixture)) }
            .isInstanceOf(MeetingAlreadyEndedException::class.java)
    }

    @Test
    fun `최초 호출자를 회의 시작자로 기록한다`() {
        val fixture = fixtures.memberWithNote()

        service(command(fixture))

        val note = noteStore.findById(requireNotNull(fixture.note.id)).orElseThrow()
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
        noteStore.saveAndFlush(fixture.note)

        service(command(fixture))

        val note = noteStore.findById(requireNotNull(fixture.note.id)).orElseThrow()
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
    }

    /** 중지된 회의는 멤버 누구나 재개한다. 새 세션의 소유자는 그 사람이 된다 — 마이크가 그 사람 것이다. */
    @Test
    fun `시작자가 아닌 멤버도 중지된 회의를 재개한다`() {
        val fixture = fixtures.memberWithNote()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.pauseMeeting()
        noteStore.saveAndFlush(fixture.note)
        val other = fixtures.addMember(fixture.workspace, "참여자")

        val result =
            service(StartTranscriptionSessionCommand(requireNotNull(other.id), requireNotNull(fixture.note.id))).session

        val created = sessionJpaRepository.findById(result.sessionId).orElseThrow()
        assertThat(created.startedByUserId).isEqualTo(requireNotNull(other.id))
        // 시작자 기록은 처음 시작한 사람 그대로다. 그것은 여전히 사실이다.
        assertThat(noteStore.findById(requireNotNull(fixture.note.id)).orElseThrow().meetingStartedById)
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
        noteStore.saveAndFlush(fixture.note)
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            requireNotNull(fixture.user.id),
            clock.instant().plusSeconds(60),
        ).also {
            it.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
            it.attach(null, clock.instant())
        }
        sessionJpaRepository.saveAndFlush(session)
        val other = fixtures.addMember(fixture.workspace, "참여자")

        assertThatThrownBy {
            service(StartTranscriptionSessionCommand(requireNotNull(other.id), requireNotNull(fixture.note.id)))
        }.isInstanceOf(ActiveTranscriptionSessionException::class.java)
    }

    @Test
    fun `같은 사용자의 동시 시작은 세션 하나를 나눠 갖는다`() {
        val fixture = fixtures.memberWithNote()
        val create = { service(command(fixture)) }

        val results = runConcurrently(create, create)

        assertThat(results).allMatch { it.isSuccess }
        assertThat(results.count { it.getOrThrow().created }).isEqualTo(1)
        assertThat(results.map { it.getOrThrow().session.sessionId }.toSet()).hasSize(1)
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

    private fun activeWithLease(sessionId: String, attachedAt: Instant, clientInstanceId: String? = null) {
        val session = requireNotNull(sessionJpaRepository.findById(sessionId).orElse(null))
        session.activate(attachedAt, noteOffsetMs = 0, sampleRate = 16_000, channelCount = 1)
        session.attach(clientInstanceId, attachedAt)
        sessionJpaRepository.saveAndFlush(session)
    }

    private fun otherCommand(fixture: MemberWithNote): StartTranscriptionSessionCommand {
        val other = fixtures.addMember(fixture.workspace, "다른 참여자")
        return StartTranscriptionSessionCommand(requireNotNull(other.id), requireNotNull(fixture.note.id))
    }

    private fun command(fixture: MemberWithNote, clientInstanceId: String? = null) = StartTranscriptionSessionCommand(
        requireNotNull(fixture.user.id),
        requireNotNull(fixture.note.id),
        clientInstanceId,
    )
}
