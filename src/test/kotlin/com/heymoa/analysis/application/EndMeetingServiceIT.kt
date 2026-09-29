package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.analysis.application.exception.MeetingNotStartedException
import com.heymoa.analysis.application.exception.MeetingRecordingException
import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.note.application.GetNoteService
import com.heymoa.note.application.MeetingStarterHandler
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteParticipantHandler
import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.log.LogCapture
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.application.AudioIngestHandler
import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.application.AudioObjectStore
import com.heymoa.transcription.application.InterruptOpenTranscriptionSessionHandler
import com.heymoa.transcription.application.OpenTranscriptionSessionCleanupHandler
import com.heymoa.transcription.application.SettleTimedOutMeetingAudioHandler
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.TranscriptionSessionLifecycleHandler
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.transcription.presentation.scheduler.SettleTimedOutMeetingAudioScheduler
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationEventPublisher
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RecordApplicationEvents
class EndMeetingServiceIT(
    private val service: EndMeetingService,
    private val getNoteService: GetNoteService,
    private val lifecycleHandler: TranscriptionSessionLifecycleHandler,
    private val settleTimedOutAudio: SettleTimedOutMeetingAudioHandler,
    private val settleTimedOutAudioScheduler: SettleTimedOutMeetingAudioScheduler,
    private val analysisFlow: ReadMeetingAnalysisFlowHandler,
    private val analysisRequests: RequestMeetingAnalysisHandler,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val audioObjectJpaRepository: com.heymoa.transcription.infra.persistence.AudioObjectJpaRepository,
    private val segmentJpaRepository: TranscriptSegmentJpaRepository,
    private val diarizationJobRepository: DiarizationJobRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val fixtures: Fixtures,
    private val clock: Clock,
    private val noteAccessHandler: NoteAccessHandler,
    private val meetingStarterHandler: MeetingStarterHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val noteQueryDao: NoteQueryDao,
    private val noteRepository: NoteRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val interruptHandler: InterruptOpenTranscriptionSessionHandler,
    private val sessionRepository: TranscriptionSessionRepository,
    private val audioObjectRepository: AudioObjectRepository,
    private val transcriptionProperties: TranscriptionProperties,
    private val transactionTemplate: TransactionTemplate,
    private val jdbcTemplate: org.springframework.jdbc.core.JdbcTemplate,
) : AbstractIntegrationTest() {
    @Autowired
    private lateinit var applicationEvents: ApplicationEvents

    @Test
    fun `종료 응답은 직후 노트 조회와 같은 값을 돌려준다`() {
        val fixture = fixtures.memberWithNote()
        startAndPause(fixture)
        val userId = requireNotNull(fixture.user.id)
        val noteId = requireNotNull(fixture.note.id)

        val ended = service(userId, noteId)
        val reloaded = getNoteService(userId, noteId)

        assertThat(ended).isEqualTo(reloaded)
        assertThat(ended.meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(ended.meetingEndedAt).isNotNull()
    }

    @Test
    fun `회의를 종료하면 종료 시각이 상태와 함께 기록된다`() {
        val fixture = fixtures.memberWithNote()
        startAndPause(fixture)
        assertThat(findNote(fixture).meetingEndedAt).isNull()

        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        val note = findNote(fixture)
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(
            note.meetingEndedAt,
        ).isCloseTo(clock.instant(), org.assertj.core.api.Assertions.within(10, ChronoUnit.SECONDS))
    }

    /**
     * **녹음 중에는 아무도 끝내지 못한다.** 전에는 종료가 ACTIVE 세션을 닫고 `TRUNCATED` 로
     * 봉인했다 — 녹음자 브라우저가 아직 못 보낸 마지막 조각이 남의 종료로 잘렸다. 중지는
     * 세션 주인만 하므로, 종료를 중지 뒤로 미루면 녹음을 멈출 수 있는 사람이 녹음자 하나가 된다.
     */
    @Test
    fun `녹음 중인 회의는 시작자도 종료할 수 없다`() {
        val fixture = fixtures.memberWithNote()
        val session = startRecording(fixture)

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingRecordingException::class.java)

        assertUntouchedWhileRecording(fixture, session)
    }

    @Test
    fun `녹음 중인 회의는 다른 멤버도 종료할 수 없다`() {
        val fixture = fixtures.memberWithNote()
        val session = startRecording(fixture)
        val other = fixtures.addMember(fixture.workspace, "참여자")

        assertThatThrownBy { service(requireNotNull(other.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingRecordingException::class.java)

        assertUntouchedWhileRecording(fixture, session)
    }

    /**
     * D-10. 끊긴 ACTIVE 세션은 워치독까지 남는다. 「열린 세션이면 녹음 중」이면 끊긴 녹음 하나가 회의 종료를
     * 몇 분씩 막는다. 녹음자 기기가 리스를 놓았으면(15초) 누구나 끝낸다.
     */
    @Test
    fun `녹음자 기기의 리스가 식었으면 다른 멤버가 종료한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                requireNotNull(fixture.user.id),
                clock.instant().plusSeconds(60),
            ).also {
                it.activate(clock.instant().minusSeconds(40), 0, CaptureContract.SAMPLE_RATE, 1)
                it.attach("tab-a", clock.instant().minusSeconds(20))
            },
        )
        val other = fixtures.addMember(fixture.workspace, "참여자")

        val lines = LogCapture(OpenTranscriptionSessionCleanupHandler::class).use { logs ->
            service(requireNotNull(other.id), requireNotNull(fixture.note.id))
            logs.lines("회의 종료 판정")
        }

        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        val closed = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(closed.endReason).isEqualTo(TranscriptionSessionEndReason.MEETING_ENDED)
        assertThat(lines.single()).contains(
            "noteId=${fixture.note.id}",
            "recording=false",
            "sessionStatus=ACTIVE",
            "leaseHeld=false",
            "leaseAgeMs=20",
        )
    }

    /**
     * 녹음하던 서버가 S3 에 올리고 ACK 한 뒤, 행을 남기기 전에 죽었다. 워치독(60초)보다 회의 종료가 먼저 오면
     * 종료가 봉인한다 — 행만 세면 소리 0 으로 굳고 `audioRetained=false` 라 화자 분리 잡이 영영 안 생긴다.
     */
    @Test
    fun `리스가 식은 세션의 소리가 S3 에만 있어도 종료가 그 소리로 봉인하고 화자 분리 잡을 만든다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        startMeeting(fixture)
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(noteId, requireNotNull(fixture.user.id), clock.instant().plusSeconds(60))
                .also {
                    it.activate(clock.instant().minusSeconds(40), 0, CaptureContract.SAMPLE_RATE, 1)
                    it.attach("tab-a", clock.instant().minusSeconds(20))
                },
        )
        val sessionId = requireNotNull(session.id)
        val store = InMemoryAudioObjectStore()
        val samples = 16_000
        assertThat(
            audioIngest(store).put(
                noteId,
                sessionId,
                1,
                SessionAudioBuffer.PendingObject(0, 0, 9, ByteArray(samples * CaptureContract.BYTES_PER_SAMPLE)),
            ),
        ).isTrue()

        endMeetingService(audioIngest(store))(requireNotNull(fixture.user.id), noteId)

        val sealed = sessionJpaRepository.findById(sessionId).orElseThrow()
        assertThat(sealed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(sealed.audioSamples).isEqualTo(samples.toLong())
        assertThat(findNote(fixture).audioRetained).isTrue()
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java).map { it.noteId })
            .containsExactly(noteId)
        assertThat(diarizationJobRepository.findByNoteId(noteId)).isNotNull()
    }

    /** 같은 구멍이 새 시작에도 있다. 워치독보다 누가 먼저 다시 시작하면 그 시작이 버려진 세션을 봉인한다. */
    @Test
    fun `새 시작이 버려진 남의 세션을 걷을 때 S3 에만 있는 소리로 봉인한다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        startMeeting(fixture)
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(noteId, requireNotNull(fixture.user.id), clock.instant().plusSeconds(60))
                .also {
                    it.activate(clock.instant().minusSeconds(600), 0, CaptureContract.SAMPLE_RATE, 1)
                    it.attach("tab-a", clock.instant().minusSeconds(600))
                },
        )
        val sessionId = requireNotNull(session.id)
        val store = InMemoryAudioObjectStore()
        val samples = 16_000
        assertThat(
            audioIngest(store).put(
                noteId,
                sessionId,
                1,
                SessionAudioBuffer.PendingObject(0, 0, 9, ByteArray(samples * CaptureContract.BYTES_PER_SAMPLE)),
            ),
        ).isTrue()
        val other = fixtures.addMember(fixture.workspace, "다른 참여자")

        startService(audioIngest(store))(StartTranscriptionSessionCommand(requireNotNull(other.id), noteId))

        val sealed = sessionJpaRepository.findById(sessionId).orElseThrow()
        assertThat(sealed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(sealed.endReason).isEqualTo(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
        assertThat(sealed.audioSamples).isEqualTo(samples.toLong())
        assertThat(findNote(fixture).audioRetained).isTrue()
    }

    /**
     * docker Q8. 녹음자 망이 조용히 끊긴 사이 다른 멤버가 회의를 끝내 세션이 봉인됐다. 망이 풀리며 옛 소켓 닫힘이 쉬던 조각의
     * 주인 확인을 이겨 detach 가 남은 소리를 올렸다 — 봉인을 안 부르는 길이다. 닫힌 뒤 들어온 행이 봉인과 종료 뒤 계기에서
     * 빠지면 화자 분리·합본이 꼬리를 못 본다.
     */
    @Test
    fun `회의 종료로 봉인된 뒤 detach 가 올린 꼬리를 봉인에 더하고 종료 뒤 봉인을 다시 알린다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        val sessionId = requireNotNull(startCooledRecording(fixture).id)
        val ingest = audioIngest(InMemoryAudioObjectStore())
        ingest.put(noteId, sessionId, 1, pcm(captureStart = 0, first = 0, last = 382, samples = 16_000))
        ingest.retryPendingRows()
        val other = fixtures.addMember(fixture.workspace, "참여자")
        endMeetingService(ingest)(requireNotNull(other.id), noteId)
        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().audioSamples).isEqualTo(16_000)

        val lines = LogCapture(TranscriptionSessionLifecycleHandler::class).use { logs ->
            ingest.put(noteId, sessionId, 1, pcm(captureStart = 16_000, first = 383, last = 551, samples = 8_000))
            ingest.retryPendingRows()
            logs.lines("닫힌 세션에 늦게 들어온 소리를 봉인에 더합니다")
        }

        val resealed = sessionJpaRepository.findById(sessionId).orElseThrow()
        assertThat(resealed.audioSamples).isEqualTo(24_000)
        assertThat(resealed.captureSpanSamples).isEqualTo(24_000)
        assertThat(findNote(fixture).recordingSeal).isEqualTo(RecordingSeal.TRUNCATED)
        assertThat(lines.single()).contains(
            "sessionId=$sessionId",
            "noteId=$noteId",
            "fromSeq=383",
            "toSeq=551",
            "audioSamples=24000",
        )
        assertThat(sealedAfterEndEvents(noteId)).isEqualTo(1)
    }

    /** 같은 꼬리가 죽은 서버의 줄에 있었다. 행은 다음 대조가 S3 에서 되살리고, 그 길도 봉인에 더한다. */
    @Test
    fun `회의 종료로 봉인된 뒤 S3 대조가 되살린 꼬리도 봉인에 더한다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        val sessionId = requireNotNull(startCooledRecording(fixture).id)
        val store = InMemoryAudioObjectStore()
        val ingest = audioIngest(store)
        ingest.put(noteId, sessionId, 1, pcm(captureStart = 0, first = 0, last = 382, samples = 16_000))
        ingest.retryPendingRows()
        val other = fixtures.addMember(fixture.workspace, "참여자")
        endMeetingService(ingest)(requireNotNull(other.id), noteId)
        audioIngest(
            store,
        ).put(noteId, sessionId, 1, pcm(captureStart = 16_000, first = 383, last = 551, samples = 8_000))

        ingest.reconcileSession(sessionId)

        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().audioSamples).isEqualTo(24_000)
        assertThat(sealedAfterEndEvents(noteId)).isEqualTo(1)
    }

    /**
     * 봉인 전(스트림 봉인 대기)에 들어온 행은 봉인을 앞당기지 않는다 — 앞당기면 분석이 스트림의 마지막 소리를 안 기다린다.
     * 스트림이 끝내 안 오면 정산이 그 행으로 센다.
     */
    @Test
    fun `스트림 봉인을 기다리는 세션에 들어온 행은 봉인을 앞당기지 않고 정산이 센다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        val sessionId = endedWhileRecordingBeforeApp694(fixture)
        val ingest = audioIngest(InMemoryAudioObjectStore())
        ingest.put(noteId, sessionId, 1, pcm(captureStart = 0, first = 0, last = 9, samples = 16_000))
        ingest.retryPendingRows()
        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().audioSamples).isNull()
        assertThat(analysisFlow(noteId)).isEqualTo(MeetingAnalysisFlowStatus.DIARIZING)

        settleTimedOutAudio.settle(noteId, sessionId, clock.instant().plusSeconds(1))

        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().audioSamples).isEqualTo(16_000)
        assertThat(findNote(fixture).audioRetained).isTrue()
        assertThat(sealedAfterEndEvents(noteId)).isEqualTo(1)
    }

    private fun startCooledRecording(fixture: MemberWithNote): TranscriptionSession {
        startMeeting(fixture)
        return sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                requireNotNull(fixture.user.id),
                clock.instant().plusSeconds(60),
            ).also {
                it.activate(clock.instant().minusSeconds(40), 0, CaptureContract.SAMPLE_RATE, 1)
                it.attach("tab-a", clock.instant().minusSeconds(20))
            },
        )
    }

    private fun pcm(captureStart: Long, first: Int, last: Int, samples: Int) = SessionAudioBuffer.PendingObject(
        captureStart,
        first,
        last,
        ByteArray(samples * CaptureContract.BYTES_PER_SAMPLE),
    )

    private fun sealedAfterEndEvents(noteId: String): Long =
        applicationEvents.stream(com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent::class.java)
            .filter { it.noteId == noteId }
            .count()

    /** 테스트 컨텍스트는 적재가 꺼져 있다. S3 만 가짜로 두고 나머지는 진짜 빈으로 조립한다 — `@MockkBean` 은 컨텍스트를 가른다. */
    private class InMemoryAudioObjectStore : AudioObjectStore {
        private val objects = mutableMapOf<String, Pair<Long, Map<String, String>>>()
        override val enabled = true

        override fun put(
            key: String,
            audio: ByteArray,
            checksum: String,
            metadata: Map<String, String>,
        ): AudioObjectStore.PutOutcome {
            objects[key] = audio.size.toLong() to metadata + (AudioObjectStore.CHECKSUM_METADATA_KEY to checksum)
            return AudioObjectStore.PutOutcome.STORED
        }

        override fun list(prefix: String) =
            objects.filterKeys { it.startsWith(prefix) }.map { AudioObjectStore.Listed(it.key, it.value.first) }

        override fun metadata(key: String) = objects[key]?.second

        override fun delete(keys: List<String>) = throw UnsupportedOperationException()
    }

    private fun audioIngest(store: AudioObjectStore) = AudioIngestHandler(
        store,
        audioObjectRepository,
        sessionRepository,
        lifecycleHandler,
        transcriptionProperties,
        TranscriptionMetrics(),
    )

    private fun cleanupHandler(audioIngest: AudioIngestHandler) = OpenTranscriptionSessionCleanupHandler(
        sessionRepository,
        interruptHandler,
        clock,
        audioIngest,
        transcriptionProperties,
    )

    private fun startService(audioIngest: AudioIngestHandler) = StartTranscriptionSessionService(
        noteAccessHandler,
        sessionRepository,
        clock,
        transcriptionProperties,
        eventPublisher,
        interruptHandler,
        cleanupHandler(audioIngest),
        transactionTemplate,
    )

    private fun endMeetingService(audioIngest: AudioIngestHandler) = EndMeetingService(
        noteAccessHandler,
        meetingStarterHandler,
        noteParticipantHandler,
        noteQueryDao,
        noteRepository,
        cleanupHandler(audioIngest),
        eventPublisher,
        clock,
        transactionTemplate,
    )

    @Test
    fun `녹음자 기기가 리스를 쥐고 있으면 판정 줄에 녹음 중으로 남긴다`() {
        val fixture = fixtures.memberWithNote()
        startRecording(fixture)

        val lines = LogCapture(OpenTranscriptionSessionCleanupHandler::class).use { logs ->
            assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
                .isInstanceOf(MeetingRecordingException::class.java)
            logs.lines("회의 종료 판정")
        }

        assertThat(lines.single()).contains("recording=true", "sessionStatus=ACTIVE", "leaseHeld=true")
    }

    /**
     * 롤링 배포에서 옛 서버는 `lease_until` 을 모르고 `last_chunk_at` 만 민다. 리스만 보면 옛 서버에서 녹음 중인 회의를
     * 새 서버가 끝낸다 (codex 적대적 리뷰 2차 P1)
     */
    @Test
    fun `옛 서버가 조각 시각만 밀고 있는 녹음은 다른 멤버도 종료할 수 없다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                requireNotNull(fixture.user.id),
                clock.instant().plusSeconds(60),
            ).also { it.activate(clock.instant().minusSeconds(600), 0, CaptureContract.SAMPLE_RATE, 1) },
        )
        jdbcTemplate.update(
            "update transcription_sessions set last_chunk_at = ? where id = ?",
            java.sql.Timestamp.from(clock.instant().minusSeconds(10)),
            session.id,
        )
        val other = fixtures.addMember(fixture.workspace, "참여자")

        assertThatThrownBy { service(requireNotNull(other.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingRecordingException::class.java)
        assertUntouchedWhileRecording(fixture, session)
    }

    @Test
    fun `녹음자가 중지한 뒤 다른 멤버가 종료하면 온전히 봉인된 채 끝난다`() {
        val fixture = fixtures.memberWithNote()
        val session = startRecording(fixture)
        val sessionId = requireNotNull(session.id)
        val other = fixtures.addMember(fixture.workspace, "참여자")
        // 스트림이 `stop` 을 받으면 봉인하고 완료한다.
        lifecycleHandler.sealAudio(sessionId, 0, 0, 16_000, cause = SealCause.STOPPED)
        lifecycleHandler.complete(sessionId, session.ownerEpoch)

        val ended = service(requireNotNull(other.id), requireNotNull(fixture.note.id))

        assertThat(ended.meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(findNote(fixture).recordingSeal).isEqualTo(RecordingSeal.COMPLETE)
        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.COMPLETED)
    }

    /** 녹음자 브라우저가 죽어도 회의가 갇히지 않는다 — 워치독이 버려진 세션을 닫아 노트를 PAUSED 로 돌린다. */
    @Test
    fun `녹음자가 떠나 워치독이 세션을 닫은 뒤에는 다른 멤버가 종료한다`() {
        val fixture = fixtures.memberWithNote()
        val session = startRecording(fixture)
        val sessionId = requireNotNull(session.id)
        val other = fixtures.addMember(fixture.workspace, "참여자")
        lifecycleHandler.interrupt(sessionId, TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.PAUSED)

        service(requireNotNull(other.id), requireNotNull(fixture.note.id))

        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        val closed = sessionJpaRepository.findById(sessionId).orElseThrow()
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(closed.endReason).isEqualTo(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
    }

    @Test
    fun `회의를 종료하면 노트가 ENDED가 되고 종료 이벤트를 발행한다`() {
        val fixture = fixtures.memberWithNote()
        startAndPause(fixture)

        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(applicationEvents.stream(NoteMeetingEndedEvent::class.java).map { it.noteId })
            .containsExactly(fixture.note.id)
    }

    @Test
    fun `이미 종료된 회의는 거부한다`() {
        val fixture = fixtures.memberWithNote()
        startAndPause(fixture)
        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingAlreadyEndedException::class.java)
    }

    @Test
    fun `시작하지 않은 회의는 종료를 거부한다`() {
        val fixture = fixtures.memberWithNote()

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingNotStartedException::class.java)
    }

    @Test
    fun `세션 완료가 먼저면 완료 상태를 유지하며 회의를 종료한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            null,
            clock.instant().plusSeconds(60),
        ).also { it.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT) }
        sessionJpaRepository.saveAndFlush(session)

        lifecycleHandler.complete(requireNotNull(session.id), session.ownerEpoch)
        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.COMPLETED)
        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
    }

    /** 소켓이 붙는 중이다. 붙는 순간 녹음이 시작되므로 녹음 중과 같다. */
    @Test
    fun `연결 중인 READY 세션이 있으면 종료를 거절한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val ready = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(requireNotNull(fixture.note.id), null, clock.instant().plusSeconds(60)),
        )

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingRecordingException::class.java)

        assertThat(sessionJpaRepository.findById(requireNotNull(ready.id)).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.READY)
        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
    }

    /**
     * **시작만 누르고 소켓을 못 붙인 채 떠난 회의다.** 시작이 READY 를 만들며 노트를 IN_PROGRESS 로
     * 올리고, 워치독은 ACTIVE 만 걷는다. 여기서도 거절하면 이 회의는 아무도 끝내지 못한다.
     */
    @Test
    fun `만료된 READY 세션만 남은 회의는 종료하고 그 세션을 닫는다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val expired = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(requireNotNull(fixture.note.id), null, clock.instant().minusSeconds(1)),
        )

        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        val interrupted = sessionJpaRepository.findById(requireNotNull(expired.id)).orElseThrow()
        assertThat(interrupted.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(interrupted.endReason).isEqualTo(TranscriptionSessionEndReason.MEETING_ENDED)
    }

    @Test
    fun `종료 뒤에 첫 오디오가 저장되고 봉인되면 화자 분리 잡을 한 번 만든다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        val sessionId = endedWhileRecordingBeforeApp694(fixture)
        assertThat(findNote(fixture).audioRetained).isFalse()
        assertThat(diarizationJobRepository.findByNoteId(noteId)).isNull()
        assertThat(analysisFlow(noteId)).isEqualTo(MeetingAnalysisFlowStatus.DIARIZING)
        assertThat(analysisRequests.request(noteId)).isNull()

        // 다른 인스턴스의 스트림 버퍼가 회의 종료 뒤에 S3와 DB로 flush되는 순서.
        audioObjectJpaRepository.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = sessionId,
                objectSeq = 0,
                s3Key = "audio/late.pcm",
                bytes = 32_000,
                checksum = "sha256:late",
                firstChunkSeq = 0,
                lastChunkSeq = 1,
                captureStartSamples = 0,
            ),
        )
        lifecycleHandler.sealAudio(sessionId, null, 1, 16_000, cause = SealCause.ENDED_WHILE_RECORDING)

        assertThat(findNote(fixture).audioRetained).isTrue()
        val jobId = requireNotNull(diarizationJobRepository.findByNoteId(noteId)?.id)
        lifecycleHandler.sealAudio(sessionId, null, 1, 16_000, cause = SealCause.ENDED_WHILE_RECORDING)
        assertThat(diarizationJobRepository.findByNoteId(noteId)?.id).isEqualTo(jobId)
    }

    // 스트림이 끝내 안 와 S3 에는 없고 전사만 남은 3초는 서버가 받은 소리다. 워치독 봉인과 같은 기준으로 센다 (codex)
    @Test
    fun `정산 시간 초과로 봉인하면 TRUNCATED 한 번과 전사만 남은 소리를 잃은 소리로 센다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        val sessionId = endedWhileRecordingBeforeApp694(fixture)
        segmentJpaRepository.saveAndFlush(TranscriptSegment.create(sessionId, noteId, 1, "마지막", 0, 3_000))

        MeterCapture().use { meters ->
            settleTimedOutAudio.settle(noteId, sessionId, clock.instant().plusSeconds(1))
            settleTimedOutAudio.settle(noteId, sessionId, clock.instant().plusSeconds(1))

            assertThat(meters.counter("transcription.session.sealed", "seal", "TRUNCATED")).isEqualTo(1.0)
            assertThat(meters.counter("transcription.audio.lost")).isEqualTo(3_000.0)
        }
    }

    @Test
    fun `종료된 스트림이 돌아오지 않으면 정산 시간 초과로 분석 대기를 푼다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        val sessionId = endedWhileRecordingBeforeApp694(fixture)
        assertThat(analysisFlow(noteId)).isEqualTo(MeetingAnalysisFlowStatus.DIARIZING)

        settleTimedOutAudio.settle(noteId, sessionId, clock.instant().plusSeconds(1))

        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().audioSamples).isZero()
        assertThat(analysisFlow(noteId)).isEqualTo(MeetingAnalysisFlowStatus.NOT_REQUESTED)
        assertThat(diarizationJobRepository.findByNoteId(noteId)).isNull()

        audioObjectJpaRepository.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = sessionId,
                objectSeq = 0,
                s3Key = "audio/after-timeout.pcm",
                bytes = 32_000,
                checksum = "sha256:after-timeout",
                firstChunkSeq = 0,
                lastChunkSeq = 1,
                captureStartSamples = 0,
            ),
        )
        lifecycleHandler.sealAudio(sessionId, null, 1, 16_000, cause = SealCause.ENDED_WHILE_RECORDING)
        assertThat(findNote(fixture).audioRetained).isTrue()
        assertThat(diarizationJobRepository.findByNoteId(noteId)).isNotNull()
    }

    @Test
    fun `예약 정산은 오래된 미봉인 종료 세션만 한 번 처리한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val noteId = requireNotNull(fixture.note.id)
        val oldTime = clock.instant().minusSeconds(180)
        val session = TranscriptionSession.create(
            noteId,
            requireNotNull(fixture.user.id),
            clock.instant().plusSeconds(60),
        ).also {
            it.activate(oldTime, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
            it.interrupt(TranscriptionSessionEndReason.MEETING_ENDED, oldTime.plusSeconds(1))
        }
        sessionJpaRepository.saveAndFlush(session)
        fixture.note.endMeeting(oldTime.plusSeconds(1))
        noteJpaRepository.saveAndFlush(fixture.note)
        val sessionId = requireNotNull(session.id)

        settleTimedOutAudioScheduler.run()

        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().audioSamples).isZero()
        assertThat(analysisFlow(noteId)).isEqualTo(MeetingAnalysisFlowStatus.NOT_REQUESTED)
        assertThat(diarizationJobRepository.findByNoteId(noteId)).isNull()
        val sealedEvents = applicationEvents.stream(
            com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent::class.java,
        )
            .filter { it.noteId == noteId }
            .count()
        assertThat(sealedEvents).isEqualTo(1)

        settleTimedOutAudioScheduler.run()
        assertThat(
            applicationEvents.stream(com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent::class.java)
                .filter { it.noteId == noteId }
                .count(),
        ).isEqualTo(1)
    }

    /**
     * **시작자 전용이던 자리다.** 먼저 버튼을 누른 사람이 회의록의 주인이 될 이유가 없었고,
     * 실사용에서 「회의를 끝낼 사람이 없다」로 나타났다. 남는 제약은 녹음 중에는 녹음자만 멈출 수
     * 있다는 것이고, 중지된 회의는 누구나 끝낸다.
     */
    @Test
    fun `중지된 회의는 시작자가 아닌 멤버도 종료한다`() {
        val fixture = fixtures.memberWithNote()
        startAndPause(fixture)
        val other = fixtures.addMember(fixture.workspace, "참여자")

        service(requireNotNull(other.id), requireNotNull(fixture.note.id))

        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
    }

    @Test
    fun `세션 완료와 회의 종료가 동시에 실행돼도 교착 없이 녹음을 온전히 닫는다`() {
        val fixture = fixtures.memberWithNote()
        val session = startRecording(fixture)
        val start = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val complete = executor.submit(
                Callable {
                    start.await()
                    lifecycleHandler.complete(requireNotNull(session.id), session.ownerEpoch)
                },
            )
            val end = executor.submit(
                Callable {
                    start.await()
                    runCatching { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
                },
            )

            complete.get(5, TimeUnit.SECONDS)
            val endResult = end.get(5, TimeUnit.SECONDS)

            // 노트 잠금을 먼저 잡은 쪽이 이긴다. 완료가 먼저면 PAUSED 가 된 회의를 종료하고,
            // 종료가 먼저면 녹음 중이라 물러난다. **어느 쪽이든 세션은 종료가 닫지 않는다.**
            assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().status)
                .isEqualTo(TranscriptionSessionStatus.COMPLETED)
            if (endResult.isSuccess) {
                assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
            } else {
                assertThat(endResult.exceptionOrNull()).isInstanceOf(MeetingRecordingException::class.java)
                assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `두 사람이 동시에 종료해도 한 번만 성공하고 종료 시각은 하나다`() {
        val fixture = fixtures.memberWithNote()
        startAndPause(fixture)
        val other = fixtures.addMember(fixture.workspace, "참여자")
        val noteId = requireNotNull(fixture.note.id)
        val start = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val attempts = listOf(requireNotNull(fixture.user.id), requireNotNull(other.id)).map { userId ->
                executor.submit(
                    Callable {
                        start.await()
                        runCatching { service(userId, noteId) }
                    },
                )
            }.map { it.get(5, TimeUnit.SECONDS) }

            assertThat(attempts.count { it.isSuccess }).isEqualTo(1)
            assertThat(attempts.mapNotNull { it.exceptionOrNull() })
                .hasOnlyElementsOfType(MeetingAlreadyEndedException::class.java)
            assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
            assertThat(findNote(fixture).meetingEndedAt).isEqualTo(
                attempts.single {
                    it.isSuccess
                }.getOrThrow().meetingEndedAt,
            )
        } finally {
            executor.shutdownNow()
        }
    }

    /** 녹음자가 소켓을 붙여 녹음하고 있는 회의. */
    private fun startRecording(fixture: MemberWithNote): TranscriptionSession {
        startMeeting(fixture)
        return sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                requireNotNull(fixture.user.id),
                clock.instant().plusSeconds(60),
            ).also {
                it.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                it.attach(null, clock.instant())
            },
        )
    }

    private fun assertUntouchedWhileRecording(fixture: MemberWithNote, session: TranscriptionSession) {
        val note = findNote(fixture)
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
        assertThat(note.meetingEndedAt).isNull()
        assertThat(note.recordingSeal).isNull()
        assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.ACTIVE)
        assertThat(applicationEvents.stream(NoteMeetingEndedEvent::class.java)).isEmpty()
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java)).isEmpty()
    }

    /**
     * 녹음 중 종료가 세션을 `MEETING_ENDED` 로 닫던 때 남은 상태. 이제 종료가 이 상태를 만들지
     * 않지만, 배포 전에 닫힌 세션은 스트림 봉인이나 정산을 여전히 기다린다.
     */
    private fun endedWhileRecordingBeforeApp694(fixture: MemberWithNote): String {
        val session = startRecording(fixture)
        session.interrupt(TranscriptionSessionEndReason.MEETING_ENDED, clock.instant())
        sessionJpaRepository.saveAndFlush(session)
        fixture.note.endMeeting(clock.instant())
        noteJpaRepository.saveAndFlush(fixture.note)
        return requireNotNull(session.id)
    }

    private fun startMeeting(fixture: MemberWithNote) {
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        noteJpaRepository.saveAndFlush(fixture.note)
    }

    private fun startAndPause(fixture: MemberWithNote) {
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.pauseMeeting()
        noteJpaRepository.saveAndFlush(fixture.note)
    }

    private fun findNote(fixture: MemberWithNote): Note =
        noteJpaRepository.findById(requireNotNull(fixture.note.id)).orElseThrow()
}
