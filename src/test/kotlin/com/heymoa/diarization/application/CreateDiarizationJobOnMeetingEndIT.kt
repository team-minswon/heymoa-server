package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/**
 * 회의가 끝나면 화자 분리 잡이 생긴다 (APP-419).
 *
 * **가드 넷이 다 「안 만드는 쪽」이다.** 소리가 없는 회의에 잡을 만들면 스케줄러가 매 주기
 * 집었다 놓기를 반복하고, 중복으로 만들면 같은 회의를 두 번 조립해 **과금이 두 배**가 된다.
 * 만드는 경로보다 안 만드는 경로가 값나가는 자리다.
 */
class CreateDiarizationJobOnMeetingEndIT(
    private val listener: CreateDiarizationJobOnMeetingEnd,
    private val jobRepository: DiarizationJobRepository,
    private val noteRepository: NoteRepository,
    private val noteParticipantRepository: NoteParticipantRepository,
    private val events: ApplicationEventPublisher,
    private val transactionManager: PlatformTransactionManager,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    /** 소리가 남은 회의. 조각이 하나라도 내구 저장되면 노트에 이 도장이 찍힌다. */
    private fun noteWithAudio(): String {
        val note = fixtures.noteOnly()
        note.markAudioRetained()
        noteRepository.save(note)
        return requireNotNull(note.id)
    }

    @Test
    fun `소리가 남은 회의가 끝나면 잡을 만든다`() {
        val noteId = noteWithAudio()

        listener.on(NoteMeetingEndedEvent(noteId))

        val job = requireNotNull(jobRepository.findByNoteId(noteId))
        assertThat(job.stage).isEqualTo(DiarizationStage.READY)
        assertThat(job.outcome).isNull()
    }

    // 잡을 만드는 순간의 수를 박는다. 제출이 다시 집혀도 이 값을 쓴다 (APP-720)
    @Test
    fun `잡에 만드는 순간의 참여자 수를 남긴다`() {
        val noteId = noteWithAudio()
        noteParticipantRepository.saveAll(
            List(3) {
                NoteParticipant.member(noteId, requireNotNull(fixtures.user().id))
            },
        )

        listener.on(NoteMeetingEndedEvent(noteId))

        assertThat(jobRepository.findByNoteId(noteId)?.participantCount).isEqualTo(3)
    }

    /** PRO-31 이전 회의가 전부 여기다 — 전사는 있는데 소리가 없다. */
    @Test
    fun `소리를 안 남긴 회의에는 잡을 안 만든다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)

        listener.on(NoteMeetingEndedEvent(noteId))

        assertThat(jobRepository.findByNoteId(noteId)).isNull()
    }

    /** 같은 회의를 두 번 조립하면 업체 과금이 두 배다. */
    @Test
    fun `이미 잡이 있으면 더 만들지 않는다`() {
        val noteId = noteWithAudio()
        val first = requireNotNull(jobRepository.save(DiarizationJob.create(noteId)).id)

        listener.on(NoteMeetingEndedEvent(noteId))

        assertThat(jobRepository.findByNoteId(noteId)?.id).isEqualTo(first)
    }

    @Test
    fun `없는 노트의 종료 이벤트는 조용히 지나간다`() {
        listener.on(NoteMeetingEndedEvent("0HZX2K7M9Q4AF"))

        assertThat(jobRepository.findByNoteId("0HZX2K7M9Q4AF")).isNull()
    }

    /**
     * 동기 리스너다 — 이벤트를 낸 트랜잭션 안에서 잡을 만들고, 그 트랜잭션이 롤백되면 잡도 사라진다 (KDoc 의 약속).
     * 커밋 뒤 리스너면 트랜잭션 안에서 잡이 안 보여 첫 단언이 깨진다. 이벤트는 실제 발행기로 낸다.
     */
    @Test
    fun `회의 종료를 감싼 트랜잭션이 롤백되면 잡도 함께 사라진다`() {
        val noteId = noteWithAudio()

        TransactionTemplate(transactionManager).execute { status ->
            events.publishEvent(NoteMeetingEndedEvent(noteId))
            assertThat(jobRepository.findByNoteId(noteId)).isNotNull()
            status.setRollbackOnly()
        }

        assertThat(jobRepository.findByNoteId(noteId)).isNull()
    }

    @Test
    fun `오디오 봉인을 감싼 트랜잭션이 롤백되면 잡도 함께 사라진다`() {
        val noteId = noteWithAudio()

        TransactionTemplate(transactionManager).execute { status ->
            events.publishEvent(NoteAudioSealedAfterMeetingEndEvent(noteId))
            assertThat(jobRepository.findByNoteId(noteId)).isNotNull()
            status.setRollbackOnly()
        }

        assertThat(jobRepository.findByNoteId(noteId)).isNull()
    }
}
