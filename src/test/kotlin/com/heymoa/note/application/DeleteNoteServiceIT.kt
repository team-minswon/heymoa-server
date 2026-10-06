package com.heymoa.note.application

import com.heymoa.analysis.application.CaptureMeetingAnalysisRequestHandler
import com.heymoa.diarization.infra.DiarizationProperties
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.outbox.infra.persistence.OutboxEventJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

class DeleteNoteServiceIT(
    private val deleteNote: DeleteNoteService,
    private val outboxEvents: OutboxEventJpaRepository,
    private val notes: NoteJpaRepository,
    private val diarization: DiarizationProperties,
    private val transactionManager: PlatformTransactionManager,
    private val fixtures: Fixtures,
    private val capture: CaptureMeetingAnalysisRequestHandler,
) : AbstractIntegrationTest() {
    @Test
    fun `노트를 지우면 녹음 정리 둘과 ai 삭제 알림 하나가 아웃박스에 남는다`() {
        val f = fixtures.memberWithNote()
        val noteId = requireNotNull(f.note.id)
        val userId = requireNotNull(f.user.id)
        val requestIds = List(2) { fixtures.meetingAnalysis(f.note, userId).id }

        deleteNote(userId, noteId)

        val rows = outboxEvents.findAll()
        assertThat(rows).allSatisfy { assertThat(it.aggregateId).isEqualTo(noteId) }
        val deleted = rows.single { it.eventType == NoteOutboxEvent.NOTE_DELETED.name }
        assertThat(deleted.payload["noteId"]).isEqualTo(noteId)
        assertThat(deleted.payload["analysisRequestIds"] as List<*>).containsExactlyInAnyOrderElementsOf(requestIds)
        assertThat(deleted.payload["analysisRequestIdsTruncated"]).isEqualTo(false)
        val deletedAt = Instant.parse(deleted.payload["deletedAt"] as String)

        val purges = rows.filter { it.eventType == NoteOutboxEvent.NOTE_AUDIO_PURGE.name }
            .sortedBy { it.nextAttemptAt }
        assertThat(purges).hasSize(2)
        // 본문의 시각은 나노초까지이고, DB 는 마이크로초로 반올림해 저장합니다(자르지 않습니다)
        assertThat(purges[0].nextAttemptAt).isCloseTo(deletedAt, within(1, ChronoUnit.MICROS))
        // 둘째는 삭제 순간 조립 중이던 잡이 lease 안에 올린 고아 합본을 줍는다
        assertThat(Duration.between(deletedAt, purges[1].nextAttemptAt)).isGreaterThan(diarization.leaseDuration)
    }

    @Test
    fun `아직 큐에 있는 분석 요청이 있어도 노트를 지우고 ai 삭제 알림에 그 요청 ID 를 싣는다`() {
        val f = fixtures.memberWithNote()
        val noteId = requireNotNull(f.note.id)
        val userId = requireNotNull(f.user.id)
        val requestId = TestTsid.of("queued")
        capture(userId, noteId, requestId)

        deleteNote(userId, noteId)

        assertThat(notes.existsById(noteId)).isFalse()
        val rows = outboxEvents.findAll()
        val deleted = rows.single { it.eventType == NoteOutboxEvent.NOTE_DELETED.name }
        assertThat(deleted.payload["analysisRequestIds"] as List<*>).containsExactly(requestId)
        // 요청 발행은 그대로 나간다. ai 가 본문을 되받으려 하면 404 를 받고 버린다
        assertThat(rows.single { it.aggregateId == requestId }.eventType).isEqualTo("MEETING_ANALYSIS_REQUESTED")
    }

    @Test
    fun `삭제 트랜잭션이 롤백되면 아웃박스도 남지 않는다`() {
        val f = fixtures.memberWithNote()
        val noteId = requireNotNull(f.note.id)

        TransactionTemplate(transactionManager).executeWithoutResult { status ->
            deleteNote(requireNotNull(f.user.id), noteId)
            status.setRollbackOnly()
        }

        assertThat(notes.existsById(noteId)).isTrue()
        assertThat(outboxEvents.findAll()).isEmpty()
    }

    @Test
    fun `분석 요청 ID 가 페이로드 상한을 넘기면 목록을 비우고 잘렸다고 표시한다`() {
        val f = fixtures.memberWithNote()
        val userId = requireNotNull(f.user.id)
        // 13자 ID 150개면 JSON 으로 2,048자를 넘는다
        repeat(150) { fixtures.meetingAnalysis(f.note, userId) }

        deleteNote(userId, requireNotNull(f.note.id))

        val deleted = outboxEvents.findAll().single { it.eventType == NoteOutboxEvent.NOTE_DELETED.name }
        assertThat(deleted.payload["analysisRequestIds"] as List<*>).isEmpty()
        assertThat(deleted.payload["analysisRequestIdsTruncated"]).isEqualTo(true)
    }
}
