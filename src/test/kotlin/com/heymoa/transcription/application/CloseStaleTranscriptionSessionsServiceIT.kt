package com.heymoa.transcription.application

import ch.qos.logback.classic.Level
import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.NoteStore
import com.heymoa.support.fixture.TranscriptAudioObjectStore
import com.heymoa.support.fixture.TranscriptSegmentStore
import com.heymoa.support.fixture.TranscriptionSessionStore
import com.heymoa.support.log.LogCapture
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.PlatformTransactionManager
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant

@RecordApplicationEvents
class CloseStaleTranscriptionSessionsServiceIT(
    @Autowired private val service: CloseStaleTranscriptionSessionsService,
    @Autowired private val sessionJpaRepository: TranscriptionSessionStore,
    @Autowired private val audioObjectJpaRepository: TranscriptAudioObjectStore,
    @Autowired private val segmentJpaRepository: TranscriptSegmentStore,
    @Autowired private val noteStore: NoteStore,
    @Autowired private val fixtures: Fixtures,
    @Autowired private val clock: Clock,
    @Autowired private val transactionManager: PlatformTransactionManager,
    @Autowired private val jdbcTemplate: JdbcTemplate,
    @Autowired private val noteQueryDao: NoteQueryDao,
) : AbstractIntegrationTest() {
    @Autowired
    private lateinit var applicationEvents: ApplicationEvents

    @Test
    fun `부착이 끊긴 채 재개 창이 지난 세션을 닫고 회의를 멈춘다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(600))

        service()

        val closed = requireNotNull(sessionJpaRepository.findById(requireNotNull(session.id)).orElse(null))
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        val note = requireNotNull(noteStore.findById(closed.noteId).orElse(null))
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.PAUSED)
    }

    @Test
    fun `워치독이 닫은 세션은 HEARTBEAT_TIMEOUT 으로 남는다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(600))

        service()

        val closed = requireNotNull(sessionJpaRepository.findById(requireNotNull(session.id)).orElse(null))
        assertThat(closed.endReason).isEqualTo(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
    }

    @Test
    fun `워치독이 닫은 회의는 TRUNCATED 로 봉인된다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(600))

        service()

        val note = requireNotNull(noteStore.findById(session.noteId).orElse(null))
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

        val note = noteStore.findById(session.noteId).orElseThrow()
        assertThat(note.audioRetained).isTrue()
        assertThat(note.recordingSeal).isEqualTo(RecordingSeal.TRUNCATED)
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java).map { it.transcriptionSessionId })
            .containsExactly(sessionId)
    }

    @Test
    fun `봉인 못 한 세션을 남은 소리와 발화로 봉인한다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(600))
        val sessionId = requireNotNull(session.id)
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
        segmentJpaRepository.saveAndFlush(TranscriptSegment.create(sessionId, session.noteId, 1, "마지막", 55_000, 58_000))

        service()

        val sealed = sessionJpaRepository.findById(sessionId).orElseThrow()
        assertThat(sealed.audioSamples).isEqualTo(800_000)
        assertThat(sealed.captureSpanSamples).isEqualTo(928_000)
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java).map { it.recordedDurationMs })
            .containsExactly(58_000L)
    }

    @Test
    fun `워치독이 봉인하면 TRUNCATED 한 번과 저장된 끝 뒤로 전사된 소리를 잃은 소리로 센다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(600))
        val sessionId = requireNotNull(session.id)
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
        segmentJpaRepository.saveAndFlush(TranscriptSegment.create(sessionId, session.noteId, 1, "마지막", 55_000, 58_000))

        MeterCapture().use { meters ->
            service()
            service()

            assertThat(meters.counter("transcription.session.sealed", "seal", "TRUNCATED")).isEqualTo(1.0)
            assertThat(meters.counter("transcription.audio.lost")).isEqualTo(8_000.0)
        }
    }

    @Test
    fun `리스가 식은 지 60초가 안 됐으면 닫지 않는다`() {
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
            logs.lines("버려진 전사 세션 종료 완료", Level.WARN)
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

    @Test
    fun `조각을 한 번도 못 받은 오래된 세션도 닫는다`() {
        val session = saveActiveSession(attachedAt = null, startedAt = clock.instant().minusSeconds(600))

        service()

        val closed = requireNotNull(sessionJpaRepository.findById(requireNotNull(session.id)).orElse(null))
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
    }

    @Test
    fun `옛 서버가 조각 시각만 미는 세션은 시작한 지 오래여도 닫지 않는다`() {
        val session = saveActiveSession(attachedAt = null, startedAt = clock.instant().minusSeconds(600))
        touchChunkLikeOldServer(requireNotNull(session.id), clock.instant().minusSeconds(10))

        service()

        assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.ACTIVE)
    }

    @Test
    fun `리스가 식었어도 옛 서버가 조각 시각을 밀고 있으면 닫지 않는다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(600))
        touchChunkLikeOldServer(requireNotNull(session.id), clock.instant().minusSeconds(10))

        service()

        assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.ACTIVE)
    }

    @Test
    fun `부착 없이 만료된 READY 세션을 READY_TIMEOUT 으로 닫고 회의를 멈추며 다른 기기에 알린다`() {
        val session = saveReadySession(expiresAt = clock.instant().minusSeconds(1))
        val sessionId = requireNotNull(session.id)

        service()

        val closed = sessionJpaRepository.findById(sessionId).orElseThrow()
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(closed.endReason).isEqualTo(TranscriptionSessionEndReason.READY_TIMEOUT)
        assertThat(noteStore.findById(closed.noteId).orElseThrow().meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        val stopped = applicationEvents.stream(NoteRecordingStoppedEvent::class.java).toList().single()
        assertThat(stopped.transcriptionSessionId).isEqualTo(sessionId)
        assertThat(stopped.meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(stopped.activeSessionStartedAt).isNull()
    }

    @Test
    fun `녹음한 뒤 재개한 READY 가 만료되면 알림이 회의의 누적 길이를 싣는다`() {
        val session = saveReadySession(expiresAt = clock.instant().minusSeconds(1), recordedMs = 60_000)
        val before = noteQueryDao.findTimingSnapshotByNoteId(session.noteId).recordedDurationMs
        assertThat(before).isEqualTo(60_000)

        service()

        val stopped = applicationEvents.stream(NoteRecordingStoppedEvent::class.java).toList().single()
        assertThat(stopped.meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(stopped.recordedDurationMs).isEqualTo(before)
        assertThat(stopped.recordedDurationMs)
            .isEqualTo(noteQueryDao.findTimingSnapshotByNoteId(session.noteId).recordedDurationMs)
    }

    @Test
    fun `만료 전 READY 세션은 그대로 둔다`() {
        val session = saveReadySession(expiresAt = clock.instant().plusSeconds(30))

        service()

        val kept = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
        assertThat(kept.status).isEqualTo(TranscriptionSessionStatus.READY)
        assertThat(noteStore.findById(kept.noteId).orElseThrow().meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
    }

    @Test
    fun `회의가 이미 끝난 노트의 만료된 READY 는 건드리지 않는다`() {
        val session = saveReadySession(expiresAt = clock.instant().minusSeconds(1))
        val note = noteStore.findById(session.noteId).orElseThrow()
        note.endMeeting(clock.instant())
        noteStore.saveAndFlush(note)

        service()

        assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.READY)
        assertThat(noteStore.findById(session.noteId).orElseThrow().meetingStatus).isEqualTo(MeetingStatus.ENDED)
    }

    @Test
    fun `버려짐 판정은 SQL 과 도메인이 같다`() {
        val now = clock.instant()
        val window = java.time.Duration.ofSeconds(60)
        val cases = listOf<Pair<Instant?, Instant?>>(
            null to null,
            null to now.minusSeconds(10),
            null to now.minusSeconds(120),
            now.minusSeconds(600) to null,
            now.minusSeconds(600) to now.minusSeconds(10),
            now.minusSeconds(600) to now.minusSeconds(120),
            now.minusSeconds(10) to null,
            now.minusSeconds(10) to now.minusSeconds(600),
        ).map { (attachedAt, lastChunkAt) ->
            val id = requireNotNull(saveActiveSession(attachedAt = attachedAt).id)
            lastChunkAt?.let { touchChunkLikeOldServer(id, it) }
            id
        }

        val readyCases = listOf(now.minusSeconds(1), now, now.plusSeconds(1)).map {
            requireNotNull(saveReadySession(expiresAt = it).id)
        }

        val listed = sessionJpaRepository.findStale(now.minus(window), now).map { it.sessionId }.toSet()

        (cases + readyCases).forEach { id ->
            val domain = sessionJpaRepository.findById(id).orElseThrow().staleReason(now, window) != null
            assertThat(listed.contains(id)).describedAs("sessionId=$id").isEqualTo(domain)
        }
        assertThat(listed.intersect(cases.toSet())).hasSize(4)
        assertThat(listed.intersect(readyCases.toSet())).hasSize(2)
    }

    @Test
    fun `잠그기 전에 완료된 세션은 닫지 않는다`() {
        val session = saveActiveSession(attachedAt = clock.instant().minusSeconds(600))
        val sessionId = requireNotNull(session.id)

        commitBehind(
            transactionManager,
            held = {
                noteStore.findByIdForUpdate(session.noteId)
                val completing = requireNotNull(sessionJpaRepository.findByIdForUpdate(sessionId))
                completing.recordAudio(16_000, 16_000)
                completing.complete(clock.instant())
                sessionJpaRepository.save(completing)
            },
            blocked = { service() },
        )

        val reloaded = requireNotNull(sessionJpaRepository.findById(sessionId).orElse(null))
        assertThat(reloaded.status).isEqualTo(TranscriptionSessionStatus.COMPLETED)
        assertThat(reloaded.audioSamples).isEqualTo(16_000)
    }

    private fun touchChunkLikeOldServer(sessionId: String, at: Instant) {
        jdbcTemplate.update(
            "update transcription_sessions set last_chunk_at = ? where id = ?",
            Timestamp.from(at),
            sessionId,
        )
    }

    private fun saveReadySession(expiresAt: Instant, recordedMs: Long? = null): TranscriptionSession {
        val fixture = fixtures.memberWithNote()
        val note = fixture.note
        note.startMeetingBy(requireNotNull(fixture.user.id))
        noteStore.saveAndFlush(note)
        val noteId = requireNotNull(note.id)
        recordedMs?.let {
            val startedAt = clock.instant().minusSeconds(600)
            val recorded = TranscriptionSession.create(noteId, null, startedAt.plusSeconds(60))
            recorded.activate(startedAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
            val samples = it * CaptureContract.SAMPLE_RATE / 1_000
            recorded.recordAudio(samples, samples)
            recorded.complete(startedAt.plusMillis(it))
            sessionJpaRepository.saveAndFlush(recorded)
        }
        return sessionJpaRepository.saveAndFlush(TranscriptionSession.create(noteId, null, expiresAt))
    }

    private fun saveActiveSession(
        attachedAt: Instant?,
        startedAt: Instant = clock.instant().minusSeconds(600),
    ): TranscriptionSession {
        val fixture = fixtures.memberWithNote()
        val note = fixture.note
        note.startMeetingBy(requireNotNull(fixture.user.id))
        noteStore.saveAndFlush(note)
        val session = TranscriptionSession.create(requireNotNull(note.id), null, startedAt.plusSeconds(60))
        session.activate(startedAt, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        attachedAt?.let { session.attach(null, it) }
        return sessionJpaRepository.saveAndFlush(session)
    }
}
