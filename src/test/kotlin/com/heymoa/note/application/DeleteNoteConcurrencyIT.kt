package com.heymoa.note.application

import com.heymoa.analysis.application.CaptureMeetingAnalysisRequestHandler
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.shared.application.AudioObjectStore
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.fixture.TestTsid
import com.heymoa.transcription.application.AudioIngestHandler
import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.TranscriptionMetrics
import com.heymoa.transcription.application.TranscriptionSessionLifecycleHandler
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap

/**
 * 노트 삭제가 다른 쓰기와 **실제로 겹칠 때** 무엇이 남는가. 순서를 정해 부르는 검사는 `DeleteNoteServiceIT` 에 있고, 여기는
 * 두 커넥션이 같은 노트를 동시에 치게 해 최종 행만 봅니다 — 어느 쪽이 이겨도 지켜야 할 불변식이 단언 대상입니다.
 */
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
) : AbstractIntegrationTest() {
    @Test
    fun `같은 노트를 셋이 동시에 지워도 하나만 성공하고 정리 아웃박스는 한 벌만 남는다`() {
        val f = fixtures.memberWithNote()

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

    /**
     * 삭제가 요청 ID 를 모은 뒤에 요청이 보관되면 ai 는 그 요청을 영영 못 지운다. 둘 다 프로젝트 → 노트 순서로 잠그니
     * 어느 쪽이 먼저든 「보관된 요청은 삭제 알림에 실린다」가 지켜져야 합니다. 경합 순서가 매번 달라 몇 바퀴 돌립니다.
     * 사용자가 누르는 수동 재요청 경로(`retryable`, READ COMMITTED)로 봅니다.
     */
    @Test
    fun `분석 요청 보관과 노트 삭제가 겹쳐도 보관된 요청은 반드시 ai 삭제 알림에 실린다`() {
        repeat(ROUNDS) { round ->
            val f = fixtures.memberWithNote()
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
            val f = fixtures.memberWithNote()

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

    /**
     * 녹음 중에 노트를 지우면 브라우저가 이미 보낸 조각이 삭제 커밋 뒤에 도착합니다. S3 에는 올라가고 ACK 도 나가지만 행은
     * 세션이 없어 FK 로 거절되고, 그때 올린 조각을 회수해야 고아가 안 남습니다.
     */
    @Test
    fun `녹음 중 노트를 지운 뒤 늦게 도착한 조각은 행 없이 저장소에서 회수된다`() {
        val f = fixtures.memberWithNote()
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
