package com.heymoa.analysis.application

import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.Agenda
import com.heymoa.note.domain.Note
import com.heymoa.project.domain.Project
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class ReadPriorNotesHandlerIT(
    private val handler: ReadPriorNotesHandler,
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val agendas: AgendaRepository,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)

    private val starter by lazy { requireNotNull(fixtures.user().id) }

    private fun meeting(project: Project, ended: Boolean): Note {
        val note = fixtures.note(project)
        note.startMeetingBy(starter)
        if (ended) note.endMeeting(Instant.now())
        return notes.save(note)
    }

    @Test
    fun `같은 프로젝트에서 먼저 시작해 끝난 노트만 안건과 명제 근거를 담아 최근 순으로 모은다`() {
        val project = fixtures.project(fixtures.workspace())
        val older = meeting(project, ended = true)
        val earlier = meeting(project, ended = true)
        meeting(project, ended = false)
        meeting(fixtures.project(fixtures.workspace()), ended = true)
        val decision = fixtures.proposals(requireNotNull(earlier.id), ProposalKind.DECISION to "화요일에 배포한다")
            .single().proposalId
        tx.executeWithoutResult {
            agendas.replaceAll(
                requireNotNull(earlier.id),
                listOf(Agenda(null, requireNotNull(earlier.id), "배포", true, listOf(decision))),
                3,
            )
        }
        val current = meeting(project, ended = false)

        val prior = handler.read(requireNotNull(current.id))

        assertThat(prior.map { it.noteId }).containsExactly(earlier.id, older.id)
        val latest = prior.first()
        assertThat(latest.agendas.single().title).isEqualTo("배포")
        assertThat(latest.agendas.single().proposalIds).containsExactly(decision)
        assertThat(latest.proposals.single().content).isEqualTo("화요일에 배포한다")
        assertThat(latest.proposals.single().evidence.map { it.text }).containsExactly("발언")
        assertThat(prior.last().agendas).isEmpty()
    }

    @Test
    fun `이전 입력은 원본 명제에 연결한 실제 업무 상태를 읽는다`() {
        val f = fixtures.memberWithNote()
        val proposals = fixtures.proposals(
            f.noteId,
            ProposalKind.ACTION_ITEM to "완료 업무",
            ProposalKind.ACTION_ITEM to "업무가 없는 명제",
        )
        val task = fixtures.task(f.projectId, taskStatus = KnowledgeTaskStatus.COMPLETED)
        fixtures.approvedTaskItem(f, requireNotNull(task.id), ReviewOriginalProposalRef(proposals[0].proposalId, 1))
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val next = fixtures.note(f.project)

        val previous = tx.execute { handler.read(requireNotNull(next.id)) }.single()

        assertThat(previous.proposals.first().taskStatus).isEqualTo(KnowledgeTaskStatus.COMPLETED)
        assertThat(previous.proposals.last().taskStatus).isNull()
    }
}
