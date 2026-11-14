package com.heymoa.analysis.application

import com.heymoa.billing.application.RecordingUsagePort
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
import com.heymoa.shared.application.AudioObjectStore
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.NoteStore
import com.heymoa.support.fixture.TranscriptSegmentStore
import com.heymoa.support.fixture.TranscriptionSessionStore
import com.heymoa.transcription.application.AudioIngestHandler
import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.application.InterruptOpenTranscriptionSessionHandler
import com.heymoa.transcription.application.OpenTranscriptionSessionCleanupHandler
import com.heymoa.transcription.application.SettleTimedOutMeetingAudioHandler
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.TranscriptionMetrics
import com.heymoa.transcription.application.TranscriptionSessionLifecycleHandler
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.presentation.scheduler.SettleTimedOutMeetingAudioScheduler
import org.assertj.core.api.Assertions.assertThat
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationEventPublisher
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * 회의 종료 통합 시험이 나눠 쓰는 뼈대(종료·봉인·정산 시험). 빈과 준비 도우미를 한 곳에 둔다.
 */
@RecordApplicationEvents
abstract class EndMeetingServiceITBase : AbstractIntegrationTest() {
    @Autowired
    protected lateinit var service: EndMeetingService

    @Autowired
    protected lateinit var newWorkspaceMeetingStartAlert:
        com.heymoa.transcription.application.NewWorkspaceMeetingStartAlert

    @Autowired
    protected lateinit var userRepository: com.heymoa.user.application.UserRepository

    @Autowired
    protected lateinit var getNoteService: GetNoteService

    @Autowired
    protected lateinit var followupRepository: com.heymoa.note.application.PausedMeetingFollowupRepository

    @Autowired
    protected lateinit var lifecycleHandler: TranscriptionSessionLifecycleHandler

    @Autowired
    protected lateinit var settleTimedOutAudio: SettleTimedOutMeetingAudioHandler

    @Autowired
    protected lateinit var settleTimedOutAudioScheduler: SettleTimedOutMeetingAudioScheduler

    @Autowired
    protected lateinit var analysisFlow: ReadMeetingAnalysisFlowHandler

    @Autowired
    protected lateinit var analysisRequests: RequestMeetingAnalysisHandler

    @Autowired
    protected lateinit var sessionJpaRepository: TranscriptionSessionStore

    @Autowired
    protected lateinit var audioObjectJpaRepository: com.heymoa.support.fixture.TranscriptAudioObjectStore

    @Autowired
    protected lateinit var segmentJpaRepository: TranscriptSegmentStore

    @Autowired
    protected lateinit var diarizationJobRepository: DiarizationJobRepository

    @Autowired
    protected lateinit var noteStore: NoteStore

    @Autowired
    protected lateinit var fixtures: Fixtures

    @Autowired
    protected lateinit var clock: Clock

    @Autowired
    protected lateinit var noteAccessHandler: NoteAccessHandler

    @Autowired
    protected lateinit var meetingStarterHandler: MeetingStarterHandler

    @Autowired
    protected lateinit var noteParticipantHandler: NoteParticipantHandler

    @Autowired
    protected lateinit var noteQueryDao: NoteQueryDao

    @Autowired
    protected lateinit var noteRepository: NoteRepository

    @Autowired
    protected lateinit var eventPublisher: ApplicationEventPublisher

    @Autowired
    protected lateinit var interruptHandler: InterruptOpenTranscriptionSessionHandler

    @Autowired
    protected lateinit var recordingUsage: RecordingUsagePort

    @Autowired
    protected lateinit var sessionRepository: TranscriptionSessionRepository

    @Autowired
    protected lateinit var audioObjectRepository: AudioObjectRepository

    @Autowired
    protected lateinit var transcriptionProperties: TranscriptionProperties

    @Autowired
    protected lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    protected lateinit var jdbcTemplate: org.springframework.jdbc.core.JdbcTemplate

    @Autowired
    protected lateinit var applicationEvents: ApplicationEvents

    protected fun startCooledRecording(fixture: MemberWithNote): TranscriptionSession {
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

    protected fun pcm(captureStart: Long, first: Int, last: Int, samples: Int) = SessionAudioBuffer.PendingObject(
        captureStart,
        first,
        last,
        ByteArray(samples * CaptureContract.BYTES_PER_SAMPLE),
    )

    protected fun sealedAfterEndEvents(noteId: String): Long =
        applicationEvents.stream(com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent::class.java)
            .filter { it.noteId == noteId }
            .count()

    protected fun audioIngest(store: AudioObjectStore) = AudioIngestHandler(
        store,
        audioObjectRepository,
        sessionRepository,
        lifecycleHandler,
        transcriptionProperties,
        TranscriptionMetrics(),
    )

    protected fun cleanupHandler(audioIngest: AudioIngestHandler) = OpenTranscriptionSessionCleanupHandler(
        sessionRepository,
        interruptHandler,
        clock,
        audioIngest,
        transcriptionProperties,
    )

    protected fun startService(audioIngest: AudioIngestHandler) = StartTranscriptionSessionService(
        noteAccessHandler,
        noteRepository,
        sessionRepository,
        clock,
        transcriptionProperties,
        eventPublisher,
        interruptHandler,
        cleanupHandler(audioIngest),
        transactionTemplate,
        newWorkspaceMeetingStartAlert,
        userRepository,
        followupRepository,
        meetingStarterHandler,
        recordingUsage,
    )

    protected fun endMeetingService(audioIngest: AudioIngestHandler) = EndMeetingService(
        noteAccessHandler,
        meetingStarterHandler,
        noteParticipantHandler,
        cleanupHandler(audioIngest),
        EndMeetingHandler(noteQueryDao, noteRepository, cleanupHandler(audioIngest), eventPublisher, clock),
        transactionTemplate,
    )

    protected fun startRecording(fixture: MemberWithNote): TranscriptionSession {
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

    protected fun assertUntouchedWhileRecording(fixture: MemberWithNote, session: TranscriptionSession) {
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
    protected fun endedWhileRecordingBeforeApp694(fixture: MemberWithNote): String {
        val session = startRecording(fixture)
        session.interrupt(TranscriptionSessionEndReason.MEETING_ENDED, clock.instant())
        sessionJpaRepository.saveAndFlush(session)
        fixture.note.endMeeting(clock.instant())
        noteStore.saveAndFlush(fixture.note)
        return requireNotNull(session.id)
    }

    protected fun startMeeting(fixture: MemberWithNote) {
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        noteStore.saveAndFlush(fixture.note)
    }

    protected fun startAndPause(fixture: MemberWithNote) {
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.pauseMeeting()
        noteStore.saveAndFlush(fixture.note)
    }

    protected fun findNote(fixture: MemberWithNote): Note =
        noteStore.findById(requireNotNull(fixture.note.id)).orElseThrow()
}

/** 테스트 컨텍스트는 적재가 꺼져 있다. S3 만 가짜로 두고 나머지는 진짜 빈으로 조립한다 — `@MockkBean` 은 컨텍스트를 가른다. */
internal class InMemoryAudioObjectStore : AudioObjectStore {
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
