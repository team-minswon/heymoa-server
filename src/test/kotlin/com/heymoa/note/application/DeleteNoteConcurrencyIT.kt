package com.heymoa.note.application

import ch.qos.logback.classic.Level
import com.heymoa.analysis.application.CaptureMeetingAnalysisRequestHandler
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.PublishMeetingAnalysisChangedHandler
import com.heymoa.analysis.application.RecordExpiredAnalysisRequestsHandler
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.note.application.dto.NewPausedMeetingFollowup
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.proposal.application.RejectTranscriptAnalysisRunHandler
import com.heymoa.proposal.application.StartTranscriptAnalysisRunHandler
import com.heymoa.proposal.application.TranscriptAnalysisRunRepository
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.TranscriptAnalysisRun
import com.heymoa.shared.application.AudioObjectStore
import com.heymoa.shared.application.MeetingAnalysisLifecycle
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.shared.infra.AnalysisRequestMetrics
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.log.LogCapture
import com.heymoa.transcription.application.AudioIngestHandler
import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.TranscriptGapRecorder
import com.heymoa.transcription.application.TranscriptGapRepository
import com.heymoa.transcription.application.TranscriptionMetrics
import com.heymoa.transcription.application.TranscriptionSessionLifecycleHandler
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.workspace.domain.WorkspaceMemberRole
import jakarta.persistence.EntityManager
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DeleteNoteConcurrencyIT(
    private val deleteNote: DeleteNoteService,
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val analysisRequests: MeetingAnalysisRequestRepository,
    private val startSession: StartTranscriptionSessionService,
    private val sessions: TranscriptionSessionRepository,
    private val audioObjects: AudioObjectRepository,
    private val lifecycle: TranscriptionSessionLifecycleHandler,
    private val transcriptionProperties: TranscriptionProperties,
    private val outboxEvents: OutboxEventStore,
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
    private val clock: Clock,
    private val transactionManager: PlatformTransactionManager,
    private val analysisProperties: AnalysisProperties,
    private val meetingLifecycle: MeetingAnalysisLifecycle,
    private val analysisChanged: PublishMeetingAnalysisChangedHandler,
    private val productEvents: RecordNoteProductEventHandler,
    private val noteRepository: NoteRepository,
    private val startRun: StartTranscriptAnalysisRunHandler,
    private val rejectRun: RejectTranscriptAnalysisRunHandler,
    private val runs: TranscriptAnalysisRunRepository,
    private val followups: PausedMeetingFollowupRepository,
    private val entityManager: EntityManager,
    private val gapRepository: TranscriptGapRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `같은 노트를 셋이 동시에 지워도 하나만 성공하고 정리 아웃박스는 한 벌만 남는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)

        val results = runConcurrently(
            { deleteNote(f.userId, f.noteId) },
            { deleteNote(f.userId, f.noteId) },
            { deleteNote(f.userId, f.noteId) },
        )

        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        assertThat(results.mapNotNull { it.exceptionOrNull() }).allMatch { it is NoteNotFoundException }
        assertThat(countNotes(f.noteId)).isZero()
        val rows = outboxEvents.findAll().filter { it.aggregateId == f.noteId }
        assertThat(rows.map { it.eventType }).containsExactlyInAnyOrder(
            NoteOutboxEvent.NOTE_AUDIO_PURGE.name,
            NoteOutboxEvent.NOTE_AUDIO_PURGE.name,
            NoteOutboxEvent.NOTE_DELETED.name,
        )
    }

    @Test
    fun `분석 요청 보관과 노트 삭제가 겹쳐도 보관된 요청은 반드시 ai 삭제 알림에 실린다`() {
        repeat(ROUNDS) { round ->
            val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
            jdbc.update("UPDATE notes SET meeting_status = 'ENDED', meeting_ended_at = now() WHERE id = ?", f.noteId)
            fixtures.proposals(f.noteId, ProposalKind.DECISION to "경합 결정")
            val requestId = TestTsid.of("race-$round")

            val (captured, deleted) = runConcurrently(
                { capture.retryable(f.userId, f.noteId, requestId) },
                { deleteNote(f.userId, f.noteId) },
            )

            assertThat(deleted.isSuccess).isTrue()
            assertThat(countNotes(f.noteId)).isZero()
            val notice = outboxEvents.findAll()
                .single { it.aggregateId == f.noteId && it.eventType == NoteOutboxEvent.NOTE_DELETED.name }
            val noticed = notice.payload["analysisRequestIds"] as List<*>
            if (captured.isSuccess) {
                assertThat(noticed).containsExactly(requestId)
            } else {
                assertThat(captured.exceptionOrNull()).isInstanceOf(NoteNotFoundException::class.java)
                assertThat(analysisRequests.findById(requestId)).isNull()
                assertThat(noticed).isEmpty()
            }
        }
    }

    @Test
    fun `녹음 시작과 노트 삭제가 겹쳐도 지워진 노트에 세션이 남지 않고 진 쪽은 노트 없음으로 거절된다`() {
        repeat(ROUNDS) {
            val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)

            val (started, deleted) = runConcurrently(
                { startSession(StartTranscriptionSessionCommand(f.userId, f.noteId, null)) },
                { deleteNote(f.userId, f.noteId) },
            )

            assertThat(deleted.isSuccess).isTrue()
            if (started.isFailure) {
                assertThat(started.exceptionOrNull()).isInstanceOf(NoteNotFoundException::class.java)
            }
            assertThat(countNotes(f.noteId)).isZero()
            assertThat(
                jdbc.queryForObject(
                    "SELECT count(*) FROM transcription_sessions WHERE note_id = ?",
                    Int::class.java,
                    f.noteId,
                ),
            ).isZero()
        }
    }

    @Test
    fun `녹음 중 노트를 지운 뒤 늦게 도착한 조각은 행 없이 저장소에서 회수된다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val session = sessions.save(
            TranscriptionSession.create(f.noteId, f.userId, clock.instant().plusSeconds(600)).apply {
                activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
            },
        )
        val sessionId = requireNotNull(session.id)
        val store = InMemoryAudioStore()
        val ingest = AudioIngestHandler(
            store,
            audioObjects,
            sessions,
            lifecycle,
            transcriptionProperties,
            TranscriptionMetrics(),
        )

        deleteNote(f.userId, f.noteId)
        val acked = ingest.put(f.noteId, sessionId, 0, SessionAudioBuffer.PendingObject(0, 0, 9, ByteArray(320) { 1 }))
        ingest.retryPendingRows()

        assertThat(acked).isTrue()
        assertThat(store.objects).isEmpty()
        assertThat(store.deleted).singleElement().asString().startsWith("notes/${f.noteId}/sessions/$sessionId/")
        assertThat(audioObjects.findAllBySessionId(sessionId)).isEmpty()
        assertThat(sessions.findNoteIdById(sessionId)).isNull()
    }

    @Test
    fun `분석 요청 만료 기록 도중 노트를 지워도 교착하지 않는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val older = analysisRequests.save(
            MeetingAnalysisRequest.create(TestTsid.of("expiry-old"), f.noteId, f.userId, "{}"),
        )
        analysisRequests.save(MeetingAnalysisRequest.create(TestTsid.of("expiry-new"), f.noteId, f.userId, "{}"))
        val firstMarked = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val holder = AtomicInteger()
        val paused = object : MeetingAnalysisRequestRepository by analysisRequests {
            override fun markExpired(id: String, now: java.time.Instant): Int =
                analysisRequests.markExpired(id, now).also {
                    if (id == older.id) {
                        holder.set(backendPid(jdbc))
                        firstMarked.countDown()
                        check(resume.await(10, TimeUnit.SECONDS)) { "재개 신호가 안 왔습니다." }
                    }
                }
        }
        val expiry = RecordExpiredAnalysisRequestsHandler(
            paused,
            noteRepository,
            analysisProperties,
            AnalysisRequestMetrics(),
            meetingLifecycle,
            analysisChanged,
            productEvents,
            TransactionTemplate(transactionManager),
        )
        val at = clock.instant().plus(analysisProperties.requestTimeout).plusSeconds(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val expiring = pool.submit<Int> { expiry.record(at) }
            assertThat(firstMarked.await(10, TimeUnit.SECONDS)).isTrue()
            val deleting = pool.submit { deleteNote(f.userId, f.noteId) }
            awaitLockWaiters(jdbc, holder.get())
            resume.countDown()

            val results =
                listOf(
                    runCatching {
                        expiring.get(20, TimeUnit.SECONDS)
                    },
                    runCatching { deleting.get(20, TimeUnit.SECONDS) },
                )
            assertThat(results.mapNotNull { it.exceptionOrNull()?.cause }).isEmpty()
        } finally {
            pool.shutdownNow()
        }
        assertThat(countNotes(f.noteId)).isZero()
    }

    @Test
    fun `전사 분석 run 접수가 노트 삭제 뒤에 줄 서면 노트 없음으로 거절된다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val command =
            ApplyTranscriptAnalysisRunCommand(f.noteId, TestTsid.of("run-start-race"), 1, 1, emptyList(), emptyList())

        commitBehind(
            transactionManager,
            held = { deleteNote(f.userId, f.noteId) },
            blocked = { assertThatThrownBy { startRun(command) }.isInstanceOf(NoteNotFoundException::class.java) },
        )

        assertThat(runs.findById(command.runId)).isNull()
    }

    @Test
    fun `전사 분석 run 거절 기록 중 노트가 지워지면 조용히 건너뛴다`() {
        val before = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val beforeRun = TranscriptAnalysisRun.start(TestTsid.of("run-reject-before"), before.noteId, 1, 1, emptyList())
        TransactionTemplate(transactionManager).executeWithoutResult { runs.saveIfAbsent(beforeRun) }
        deleteNote(before.userId, before.noteId)
        rejectRun(beforeRun.id, "SEQUENCE_RANGE_INVALID")

        val behind = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val behindRun = TranscriptAnalysisRun.start(TestTsid.of("run-reject-behind"), behind.noteId, 1, 1, emptyList())
        TransactionTemplate(transactionManager).executeWithoutResult { runs.saveIfAbsent(behindRun) }
        commitBehind(
            transactionManager,
            held = { deleteNote(behind.userId, behind.noteId) },
            blocked = { rejectRun(behindRun.id, "SEQUENCE_RANGE_INVALID") },
        )

        assertThat(runs.findById(beforeRun.id)).isNull()
        assertThat(runs.findById(behindRun.id)).isNull()
    }

    @Test
    fun `중지 회의 후속 행 생성이 노트 삭제 뒤에 줄 서면 FK 위반 없이 0행이다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val sessionId = requireNotNull(fixtures.session(f.noteId).id)
        val now = clock.instant()
        val row = NewPausedMeetingFollowup(f.noteId, sessionId, now, f.userId, now, now)

        commitBehind(
            transactionManager,
            // JPA 는 DELETE 를 커밋 때 내보내므로, 노트 행이 지워진 순간에 줄 세우려고 먼저 내보냅니다
            held = {
                deleteNote(f.userId, f.noteId)
                entityManager.flush()
            },
            blocked = { assertThat(followups.insertIfAbsent(row, now)).isZero() },
        )
    }

    @Test
    fun `전사 공백 기록이 노트 삭제 뒤에 줄 서면 WARN 없이 스스로 버린다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val sessionId = requireNotNull(fixtures.session(f.noteId).id)
        val recorder = TranscriptGapRecorder(sessionId, 1, gapRepository)
        recorder.add(TranscriptGap.Kind.TRIM, 0, 1_000)

        LogCapture(TranscriptGapRecorder::class).use { log ->
            commitBehind(
                transactionManager,
                held = {
                    deleteNote(f.userId, f.noteId)
                    entityManager.flush()
                },
                blocked = { recorder.flush() },
            )

            assertThat(log.lines("전사 공백 기록 실패")).isEmpty()
            assertThat(log.lines("전사 공백 기록 건너뜀", Level.INFO)).hasSize(1)
        }
        assertThat(recorder.hasUnsaved()).isFalse()
        assertThat(recorder.add(TranscriptGap.Kind.TRIM, 1_000, 2_000)).isZero()
    }

    private fun countNotes(noteId: String): Int =
        requireNotNull(jdbc.queryForObject("SELECT count(*) FROM notes WHERE id = ?", Int::class.java, noteId))

    private class InMemoryAudioStore : AudioObjectStore {
        val objects = ConcurrentHashMap<String, ByteArray>()
        val metadata = ConcurrentHashMap<String, Map<String, String>>()
        val deleted = mutableListOf<String>()
        override val enabled = true

        override fun put(
            key: String,
            audio: ByteArray,
            checksum: String,
            metadata: Map<String, String>,
        ): AudioObjectStore.PutOutcome {
            objects[key] = audio
            this.metadata[key] = metadata + (AudioObjectStore.CHECKSUM_METADATA_KEY to checksum)
            return AudioObjectStore.PutOutcome.STORED
        }

        override fun list(prefix: String) =
            objects.filterKeys { it.startsWith(prefix) }.map { AudioObjectStore.Listed(it.key, it.value.size.toLong()) }

        override fun metadata(key: String) = metadata[key]

        override fun delete(keys: List<String>) {
            keys.forEach { objects.remove(it) }
            deleted += keys
        }
    }

    private companion object {
        const val ROUNDS = 5
    }
}
