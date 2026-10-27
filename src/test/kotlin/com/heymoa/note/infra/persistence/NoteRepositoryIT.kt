package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.shared.domain.Language
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.NoteStore
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.temporal.ChronoUnit

class NoteRepositoryIT(
    private val noteStore: NoteStore,
    private val noteRepository: NoteRepository,
    private val fixtures: Fixtures,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)

    @Test
    fun `존재하지 않는 프로젝트의 노트는 저장할 수 없다`() {
        assertThatThrownBy {
            noteStore.saveAndFlush(Note.create("0HZX2K7M9Q4AB", "회의"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `저장하면 식별자와 감사 시각이 채워진 모델을 돌려주고 넘긴 모델은 그대로다`() {
        val project = fixtures.project(fixtures.workspace())
        val unsaved = Note.create(requireNotNull(project.id), "회의")

        val saved = noteRepository.save(unsaved)

        assertThat(unsaved.id).isNull()
        assertThat(unsaved.createdAt).isNull()
        assertThat(saved.id).hasSize(13)
        assertThat(saved.createdAt).isAfter(Instant.EPOCH)
        assertThat(saved.updatedAt).isAfter(Instant.EPOCH)
        assertThat(noteRepository.findById(requireNotNull(saved.id))?.title).isEqualTo("회의")
    }

    @Test
    fun `최초 회의 언어와 미설정은 저장 후 재개해도 보존됩니다`() {
        for (language in listOf(Language.EN, null)) {
            val id = requireNotNull(fixtures.note(fixtures.project(fixtures.workspace())).id)
            val starter = requireNotNull(fixtures.user().id)
            val other = requireNotNull(fixtures.user().id)
            val note = requireNotNull(noteRepository.findById(id))
            note.startMeetingBy(starter, language)
            note.pauseMeeting()
            noteRepository.save(note)

            val loaded = requireNotNull(noteRepository.findById(id))
            assertThat(loaded.language).isEqualTo(language)
            loaded.startMeetingBy(other, Language.KO)
            noteRepository.save(loaded)
            assertThat(noteRepository.findById(id)?.language).isEqualTo(language)
        }
    }

    // 도메인 모델은 영속 컨텍스트에 붙어 있지 않아, save 를 부르지 않으면 변경이 어디에도 반영되지 않는다
    @Test
    fun `바꾼 모델은 저장해야 반영된다`() {
        val id = requireNotNull(fixtures.note(fixtures.project(fixtures.workspace())).id)
        val starterId = requireNotNull(fixtures.user().id)
        val loaded = requireNotNull(noteRepository.findById(id))

        loaded.startMeetingBy(starterId)
        assertThat(requireNotNull(noteRepository.findById(id)).meetingStatus).isEqualTo(MeetingStatus.NOT_STARTED)

        val updated = noteRepository.save(loaded)

        assertThat(updated.meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
        assertThat(updated.meetingStartedById).isEqualTo(starterId)
        assertThat(requireNotNull(noteRepository.findById(id)).meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
    }

    @Test
    fun `저장 뒤 되읽어 돌려주는 감사 시각은 DB 가 저장한 마이크로초 정밀도다`() {
        val id = requireNotNull(fixtures.note(fixtures.project(fixtures.workspace())).id)
        val loaded = requireNotNull(noteRepository.findById(id))
        loaded.updateTitle("바뀐 회의")

        // 되읽기(refresh)는 트랜잭션 안에서만 된다 — 회의 종료가 부르는 자리와 같다
        val refreshed = requireNotNull(tx.execute { noteRepository.saveAndRefresh(loaded) })

        assertThat(refreshed.updatedAt).isEqualTo(refreshed.updatedAt?.truncatedTo(ChronoUnit.MICROS))
        assertThat(refreshed.updatedAt).isEqualTo(noteRepository.findById(id)?.updatedAt)
        assertThat(refreshed.title).isEqualTo("바뀐 회의")
    }
}
