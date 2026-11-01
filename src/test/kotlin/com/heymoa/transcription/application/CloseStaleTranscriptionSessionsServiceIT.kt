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

/**
 * **없으면 노트가 잠긴다.** 조각만 안 오는 세션이 `ACTIVE` 로 남으면 사용자가 돌아와도 다시
 * 시작을 못 한다 — 노트당 열린 세션은 하나이고 새 세션은 `READY` 여야 한다.
 */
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

    // stop 을 못 받았다는 뜻이다. 받았으면 정상 종료 경로가 먼저 닫았을 것이다.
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
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java).map { it.recordedDurationMs })
            .containsExactly(58_000L)
    }

    // 스트림이 죽어 행 뒤로 전사만 남은 8초는 서버가 받았는데 S3 에 없는 소리다. 봉인 판정과 함께 한 번 센다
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

    // 연결만 하고 조각을 하나도 안 보낸 세션이다. last_chunk_at 이 null 이라 시작 시각으로 판정한다.
    @Test
    fun `조각을 한 번도 못 받은 오래된 세션도 닫는다`() {
        val session = saveActiveSession(attachedAt = null, startedAt = clock.instant().minusSeconds(600))

        service()

        val closed = requireNotNull(sessionJpaRepository.findById(requireNotNull(session.id)).orElse(null))
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
    }

    /**
     * 롤링 배포에서 신·구 서버가 함께 돈다. 옛 서버의 녹음은 `lease_until` 을 모르고 `last_chunk_at` 만 15초마다 민다.
     * 시작 시각으로 판정하면 시작한 지 60초 넘은 정상 녹음을 닫는다 (codex 적대적 리뷰 P1).
     */
    @Test
    fun `옛 서버가 조각 시각만 미는 세션은 시작한 지 오래여도 닫지 않는다`() {
        val session = saveActiveSession(attachedAt = null, startedAt = clock.instant().minusSeconds(600))
        touchChunkLikeOldServer(requireNotNull(session.id), clock.instant().minusSeconds(10))

        service()

        assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.ACTIVE)
    }

    // 새 서버에서 시작한 녹음이 끊겨 아직 내려가지 않은 옛 서버로 다시 붙은 경우다. 옛 서버는 리스를 안 민다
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

    /**
     * 재개한 READY 가 만료되면 이벤트는 회의의 누적 길이를 실어야 한다. 화면(`note-lifecycle-cache.ts`)은 캐시보다 짧은 길이의
     * 이벤트를 늦게 온 옛 프레임으로 보고 상태까지 버린다 — 0 을 보내면 다른 기기가 진행 중으로 남는다.
     */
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

    /** 목록 조회(SQL)와 잠근 뒤 재판정(도메인)이 갈리면, 목록에 안 뜨거나 떠도 못 닫는 세션이 생긴다. */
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

        // READY 는 만료 시각 정각부터 만료다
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

    /** dev 의 `touchChunk` 와 같은 UPDATE 다. PRO-51 전 서버는 `lease_until` 을 모른다. */
    private fun touchChunkLikeOldServer(sessionId: String, at: Instant) {
        jdbcTemplate.update(
            "update transcription_sessions set last_chunk_at = ? where id = ?",
            Timestamp.from(at),
            sessionId,
        )
    }

    /** [recordedMs] 를 주면 그 길이의 끝난 녹음 하나 뒤에 재개한 READY 다. */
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
