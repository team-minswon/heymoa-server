package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.analysis.application.exception.MeetingNotStartedException
import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.note.application.GetNoteService
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.SettleTimedOutMeetingAudioHandler
import com.heymoa.transcription.application.TranscriptionSessionLifecycleHandler
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.transcription.presentation.scheduler.SettleTimedOutMeetingAudioScheduler
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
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
    private val diarizationJobRepository: DiarizationJobRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val fixtures: Fixtures,
    private val clock: Clock,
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
     * 전에는 여기서 409 를 던졌다. 그 거절이 web 에게 「STOMP `stop` → `completed` 대기 → REST」
     * 순서를 강제했고, 그 순서가 어긋나면 회의가 워치독이 돌 때까지 물렸다.
     *
     * **닫기만 하면 안 된다** — 세션을 닫는 다른 세 경로가 전부 하는 둘(봉인 도장, 정지 이벤트)을
     * 같이 해야 한다. 빠지면 `recordingSeal` 이 null(= 아직 판정 전)로 굳고 화면은 녹음이 멈춘 줄 모른다.
     */
    @Test
    fun `ACTIVE 전사 세션을 닫고 봉인과 정지 이벤트를 남기며 종료한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val startedAt = clock.instant().minusSeconds(10)
        fixture.note.markMeetingStartedAt(startedAt)
        noteJpaRepository.saveAndFlush(fixture.note)
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            null,
            clock.instant().plusSeconds(60),
        ).also { it.activate(startedAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT) }
        sessionJpaRepository.saveAndFlush(session)

        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        val closed = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(closed.endReason).isEqualTo(TranscriptionSessionEndReason.MEETING_ENDED)
        val note = findNote(fixture)
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.ENDED)
        // stop 을 못 받았으므로 끝을 못 받은 것이다 — 워치독과 같은 규칙이다.
        assertThat(note.recordingSeal).isEqualTo(RecordingSeal.TRUNCATED)
        val stopped = applicationEvents.stream(NoteRecordingStoppedEvent::class.java).findFirst().orElseThrow()
        assertThat(stopped.meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(stopped.meetingStartedAt).isEqualTo(note.meetingStartedAt)
        assertThat(stopped.recordedDurationMs).isGreaterThanOrEqualTo(10_000)
        assertThat(stopped.activeSessionStartedAt).isNull()
        val ended = applicationEvents.stream(NoteMeetingEndedEvent::class.java).findFirst().orElseThrow()
        assertThat(ended.meetingStartedAt).isEqualTo(note.meetingStartedAt)
        assertThat(ended.recordedDurationMs).isGreaterThanOrEqualTo(10_000)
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

        lifecycleHandler.complete(requireNotNull(session.id))
        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.COMPLETED)
        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
    }

    @Test
    fun `READY 전사 세션은 중단하고 종료를 진행한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val ready = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(requireNotNull(fixture.note.id), null, clock.instant().plusSeconds(60)),
        )

        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        val interrupted = sessionJpaRepository.findById(requireNotNull(ready.id)).orElseThrow()
        assertThat(interrupted.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(interrupted.endReason).isEqualTo(TranscriptionSessionEndReason.MEETING_ENDED)
    }

    /**
     * **화자 분리 잡이 안 생기던 자리다.** 종료 이벤트의 소비자가 **같은 트랜잭션에서 즉시**
     * 돌면서 `audioRetained` 를 보는데, 그 값은 스트림이 나중에 봉인할 때 찍힌다. 첫 녹음
     * 도중 종료하면 소비자가 「소리 없음」으로 영구히 건너뛰고, 뒤늦은 봉인은 그 이벤트를
     * 다시 내지 않는다.
     */
    @Test
    fun `첫 녹음 도중 종료해도 소리가 남았으면 노트에 표시한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            null,
            clock.instant().plusSeconds(60),
        ).also { it.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT) }
        sessionJpaRepository.saveAndFlush(session)
        audioObjectJpaRepository.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = requireNotNull(session.id),
                objectSeq = 0,
                s3Key = "audio/1.pcm",
                bytes = 32_000,
                checksum = "sha256:0",
                firstChunkSeq = 0,
                lastChunkSeq = 1,
                captureStartSamples = 0,
            ),
        )

        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(findNote(fixture).audioRetained).isTrue()
    }

    /** 소리가 하나도 안 올라간 세션이면 표시하지 않는다 — 없는 것을 있다고 하면 조립이 빈손으로 돈다. */
    @Test
    fun `적재된 소리가 없으면 표시하지 않는다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            null,
            clock.instant().plusSeconds(60),
        ).also { it.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT) }
        sessionJpaRepository.saveAndFlush(session)

        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(findNote(fixture).audioRetained).isFalse()
    }

    @Test
    fun `종료 뒤에 첫 오디오가 저장되고 봉인되면 화자 분리 잡을 한 번 만든다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val noteId = requireNotNull(fixture.note.id)
        val session = TranscriptionSession.create(
            noteId,
            requireNotNull(fixture.user.id),
            clock.instant().plusSeconds(60),
        ).also { it.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT) }
        sessionJpaRepository.saveAndFlush(session)
        val sessionId = requireNotNull(session.id)

        service(requireNotNull(fixture.user.id), noteId)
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
        lifecycleHandler.sealAudio(sessionId, 16_000, 16_000, null, RecordingSeal.TRUNCATED)

        assertThat(findNote(fixture).audioRetained).isTrue()
        val jobId = requireNotNull(diarizationJobRepository.findByNoteId(noteId)?.id)
        lifecycleHandler.sealAudio(sessionId, 16_000, 16_000, null, RecordingSeal.TRUNCATED)
        assertThat(diarizationJobRepository.findByNoteId(noteId)?.id).isEqualTo(jobId)
    }

    @Test
    fun `종료된 스트림이 돌아오지 않으면 정산 시간 초과로 분석 대기를 푼다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val noteId = requireNotNull(fixture.note.id)
        val session = TranscriptionSession.create(
            noteId,
            requireNotNull(fixture.user.id),
            clock.instant().plusSeconds(60),
        ).also { it.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT) }
        sessionJpaRepository.saveAndFlush(session)
        val sessionId = requireNotNull(session.id)

        service(requireNotNull(fixture.user.id), noteId)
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
        lifecycleHandler.sealAudio(sessionId, 16_000, 16_000, null, RecordingSeal.TRUNCATED)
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
     * 실사용에서 「회의를 끝낼 사람이 없다」로 나타났다. 남는 제약은 남의 마이크를 못 끄는 것
     * 하나이고 그것은 전사 세션 소유자가 지킨다.
     */
    @Test
    fun `시작자가 아닌 멤버도 회의를 종료한다`() {
        val fixture = fixtures.memberWithNote()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        noteJpaRepository.saveAndFlush(fixture.note)
        val other = fixtures.addMember(fixture.workspace, "참여자")

        service(requireNotNull(other.id), requireNotNull(fixture.note.id))

        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
    }

    @Test
    fun `세션 완료와 회의 종료가 동시에 실행돼도 교착 없이 회의를 종료한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            null,
            clock.instant().plusSeconds(60),
        ).also { it.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT) }
        sessionJpaRepository.saveAndFlush(session)
        val start = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val complete = executor.submit(
                Callable {
                    start.await()
                    lifecycleHandler.complete(requireNotNull(session.id))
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

            // **결과가 하나로 정해지지 않는다.** 둘 다 같은 행을 잠그고 닫으려 하므로 먼저 잡은
            // 쪽이 이긴다 — 스트림이 먼저면 COMPLETED, 종료가 먼저면 INTERRUPTED 다. 전에는
            // 종료가 409 로 물러나서 항상 COMPLETED 였는데, 그 확정성의 대가가 「web 이 먼저
            // 끊어야 한다」는 전제였다. 지켜야 할 것은 **교착이 없고 세션이 열린 채 남지 않는 것**이다.
            val closed = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
            assertThat(closed.status).isIn(
                TranscriptionSessionStatus.COMPLETED,
                TranscriptionSessionStatus.INTERRUPTED,
            )
            assertThat(endResult.isSuccess).isTrue()
            assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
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
