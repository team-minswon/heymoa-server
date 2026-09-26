package com.heymoa.transcription.application

import ch.qos.logback.classic.Level
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.log.LogCapture
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.persistence.AudioObjectJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock
import java.time.Instant

/**
 * **없으면 노트가 잠긴다.** 조각만 안 오는 세션이 `ACTIVE` 로 남으면 사용자가 돌아와도 다시
 * 시작을 못 한다 — 노트당 열린 세션은 하나이고 새 세션은 `READY` 여야 한다.
 */
@RecordApplicationEvents
class CloseStaleTranscriptionSessionsServiceIT(
    @Autowired private val service: CloseStaleTranscriptionSessionsService,
    @Autowired private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    @Autowired private val audioObjectJpaRepository: AudioObjectJpaRepository,
    @Autowired private val segmentJpaRepository: TranscriptSegmentJpaRepository,
    @Autowired private val noteJpaRepository: NoteJpaRepository,
    @Autowired private val fixtures: Fixtures,
    @Autowired private val clock: Clock,
    @Autowired private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Autowired
    private lateinit var applicationEvents: ApplicationEvents

    @Test
    fun `부착이 끊긴 채 재개 창이 지난 세션을 닫고 회의를 멈춘다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(600))

        service()

        val closed = requireNotNull(sessionJpaRepository.findById(requireNotNull(session.id)).orElse(null))
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        val note = requireNotNull(noteJpaRepository.findById(closed.noteId).orElse(null))
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.PAUSED)
    }

    @Test
    fun `워치독이 닫은 세션은 HEARTBEAT_TIMEOUT 으로 남는다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(600))

        service()

        val closed = requireNotNull(sessionJpaRepository.findById(requireNotNull(session.id)).orElse(null))
        assertThat(closed.endReason).isEqualTo(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
    }

    // stop 을 못 받았다는 뜻이다. 받았으면 정상 종료 경로가 먼저 닫았을 것이다.
    @Test
    fun `워치독이 닫은 회의는 TRUNCATED 로 봉인된다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(600))

        service()

        val note = requireNotNull(noteJpaRepository.findById(session.noteId).orElse(null))
        assertThat(note.recordingSeal).isEqualTo(RecordingSeal.TRUNCATED)
    }

    @Test
    fun `워치독이 세션을 닫을 때 저장된 소리를 표시하고 정지 이벤트를 낸다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(600))
        val sessionId = requireNotNull(session.id)
        audioObjectJpaRepository.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = sessionId,
                objectSeq = 0,
                s3Key = "audio/stale-watchdog.pcm",
                bytes = 32_000,
                checksum = "sha256:0",
                firstChunkSeq = 0,
                lastChunkSeq = 1,
                captureStartSamples = 0,
            ),
        )

        service()

        val note = noteJpaRepository.findById(session.noteId).orElseThrow()
        assertThat(note.audioRetained).isTrue()
        assertThat(note.recordingSeal).isEqualTo(RecordingSeal.TRUNCATED)
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java).map { it.transcriptionSessionId })
            .containsExactly(sessionId)
    }

    /**
     * **서버가 SIGKILL 로 죽었다.** 스트림이 봉인을 못 했으므로 길이가 비고, 그대로 두면 다음
     * 세션의 원점이 벽시계(시작 → 워치독)가 되어 죽은 시간이 회의 축에 소리 없이 끼어든다.
     * 남은 것으로 길이를 정한다 — S3 에 올라간 소리와, 그보다 뒤까지 저장된 발화.
     */
    @Test
    fun `봉인 못 한 세션을 남은 소리와 발화로 봉인한다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(600))
        val sessionId = requireNotNull(session.id)
        // 캡처 원점이 0 이 아니다. 50초 분량이 올라갔다
        audioObjectJpaRepository.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = sessionId,
                objectSeq = 0,
                epoch = 1,
                s3Key = "audio/killed.pcm",
                bytes = 1_600_000,
                checksum = "sha256:0",
                firstChunkSeq = 0,
                lastChunkSeq = 499,
                captureStartSamples = 1_000_000,
            ),
        )
        // 마지막 flush 뒤 8초가 더 전사됐다
        segmentJpaRepository.saveAndFlush(TranscriptSegment.create(sessionId, session.noteId, 1, "마지막", 55_000, 58_000))

        service()

        val sealed = sessionJpaRepository.findById(sessionId).orElseThrow()
        assertThat(sealed.audioSamples).isEqualTo(800_000)
        assertThat(sealed.captureSpanSamples).isEqualTo(928_000)
        assertThat(sessionJpaRepository.sumEndedDurationMs(session.noteId)).isEqualTo(58_000)
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java).map { it.recordedDurationMs })
            .containsExactly(58_000L)
    }

    // D-14. 브라우저는 끊김을 알아챈 뒤 30초에 포기한다. 그보다 늦게 닫아야 돌아온 브라우저가 받을 세션이 있다
    @Test
    fun `리스가 식은 지 60초가 안 됐으면 닫지 않는다`() {
        // 리스는 마지막 갱신 15초 뒤에 식는다. 70초 전 갱신이면 식은 지 55초다
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(70))

        service()

        val kept = requireNotNull(sessionJpaRepository.findById(requireNotNull(session.id)).orElse(null))
        assertThat(kept.status).isEqualTo(TranscriptionSessionStatus.ACTIVE)
    }

    @Test
    fun `리스가 식은 지 60초가 지나면 닫고 WARN 한 줄을 남긴다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(80))

        val lines = LogCapture(CloseStaleTranscriptionSessionsService::class).use { logs ->
            service()
            logs.lines("버려진 전사 세션을 닫습니다", Level.WARN)
        }

        val closed = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(lines.single { it.contains("sessionId=${session.id}") }).contains(
            "noteId=${session.noteId}",
            "leaseAgeMs=80",
            "abandonAfterMs=60000",
            "seal=TRUNCATED",
        )
    }

    @Test
    fun `리스가 살아 있는 세션은 안 건드린다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(10))

        service()

        val kept = requireNotNull(sessionJpaRepository.findById(requireNotNull(session.id)).orElse(null))
        assertThat(kept.status).isEqualTo(TranscriptionSessionStatus.ACTIVE)
    }

    // 연결만 하고 조각을 하나도 안 보낸 세션이다. last_chunk_at 이 null 이라 시작 시각으로 판정한다.
    @Test
    fun `조각을 한 번도 못 받은 오래된 세션도 닫는다`() {
        val session = saveActiveSession(attachedAt = null, startedAt = clock.instant().minusSeconds(600))

        service()

        val closed = requireNotNull(sessionJpaRepository.findById(requireNotNull(session.id)).orElse(null))
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
    }

    /**
     * 목록에 뜬 뒤 잠그기 전에 클라이언트가 정상 종료할 수 있다. 잠근 뒤 다시 판정하는데,
     * 그 판정이 **잠그기 전 스냅샷**을 보면 완료된 세션을 중단으로 덮고 소리 길이까지 지운다.
     */
    @Test
    fun `잠그기 전에 완료된 세션은 닫지 않는다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(600))
        val sessionId = requireNotNull(session.id)

        commitBehind(
            transactionManager,
            held = {
                noteJpaRepository.findByIdForUpdate(session.noteId)
                val completing = requireNotNull(sessionJpaRepository.findByIdForUpdate(sessionId))
                completing.recordAudio(16_000, 16_000)
                completing.complete(clock.instant())
            },
            blocked = { service() },
        )

        val reloaded = requireNotNull(sessionJpaRepository.findById(sessionId).orElse(null))
        assertThat(reloaded.status).isEqualTo(TranscriptionSessionStatus.COMPLETED)
        assertThat(reloaded.audioSamples).isEqualTo(16_000)
    }

    private fun saveActiveSession(
        attachedAt: Instant?,
        startedAt: Instant = clock.instant().minusSeconds(600),
    ): TranscriptionSession {
        val fixture = fixtures.memberWithNote()
        val note = fixture.note
        note.startMeetingBy(requireNotNull(fixture.user.id))
        noteJpaRepository.saveAndFlush(note)
        val session = TranscriptionSession.create(requireNotNull(note.id), null, startedAt.plusSeconds(60))
        session.activate(startedAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        attachedAt?.let { session.attach(null, it) }
        return sessionJpaRepository.saveAndFlush(session)
    }
}
