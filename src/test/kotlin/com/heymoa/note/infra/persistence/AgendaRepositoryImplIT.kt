package com.heymoa.note.infra.persistence

import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.application.NoteAgendaRepository
import com.heymoa.note.domain.Agenda
import com.heymoa.note.domain.NoteAgenda
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

class AgendaRepositoryImplIT(
    private val repository: AgendaRepository,
    private val noteAgendas: NoteAgendaRepository,
    private val fixtures: Fixtures,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)

    private fun agenda(noteId: String, title: String, id: String? = null, members: List<String> = emptyList()) =
        Agenda(id, noteId, title, false, members)

    @Test
    fun `통째로 바꾸면 이어 쓴 안건은 고치고 새 안건은 넣고 빠진 안건은 지운다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val first = tx.execute {
            repository.replaceAll(noteId, listOf(agenda(noteId, "일정"), agenda(noteId, "예산")), 10)
        }!!
        val (schedule, budget) = first

        tx.executeWithoutResult {
            repository.replaceAll(
                noteId,
                listOf(
                    budget.copy(
                        title = "예산 확정",
                        completed = true,
                        proposalIds = listOf("P1", "P2"),
                        conclusions = listOf(Agenda.Sentence("확정했다", listOf("P2"))),
                        origin = Agenda.Origin("0HZREQUEST1AB", "r1"),
                    ),
                    agenda(noteId, "채용", members = listOf("P3")),
                ),
                42,
            )
        }

        val read = repository.findAllByNoteId(noteId)
        assertThat(read.map { it.title }).containsExactly("예산 확정", "채용")
        assertThat(read.first().id).isEqualTo(budget.id)
        assertThat(read.first().proposalIds).containsExactly("P1", "P2")
        assertThat(read.first().conclusions).containsExactly(Agenda.Sentence("확정했다", listOf("P2")))
        assertThat(read.first().origin).isEqualTo(Agenda.Origin("0HZREQUEST1AB", "r1"))
        assertThat(read.map { it.id }).doesNotContain(schedule.id)
        assertThat(repository.findAsOfSequence(noteId)).isEqualTo(42)
    }

    @Test
    fun `사전 안건은 그대로 안건이 되고 사전 안건 CRUD 는 사람이 적은 행만 읽는다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        tx.executeWithoutResult {
            noteAgendas.save(NoteAgenda.create(noteId, "0HZUSER0001AB", "사람이 적은 안건"))
            repository.replaceAll(
                noteId,
                repository.findAllByNoteId(noteId) + agenda(noteId, "일꾼이 만든 안건"),
                5,
            )
        }

        assertThat(noteAgendas.findAllByNoteId(noteId).map { it.content }).containsExactly("사람이 적은 안건")
        assertThat(repository.findAllByNoteId(noteId).map { it.title }).containsExactly("사람이 적은 안건", "일꾼이 만든 안건")
    }
}
