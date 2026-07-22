package com.heymoa.agentcontext.application

import com.heymoa.agentchat.saveMemberWithNote
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class GetInternalWorkspaceNotesServiceIT(
    private val service: GetInternalWorkspaceNotesService,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
) : AbstractIntegrationTest() {
    private fun fixture() = saveMemberWithNote(
        workspaceJpaRepository,
        userJpaRepository,
        memberJpaRepository,
        projectJpaRepository,
        noteJpaRepository,
    )

    @Test
    fun `워크스페이스의 노트를 분석 존재 여부와 함께 반환하고 다른 워크스페이스는 제외한다`() {
        val fixture = fixture()
        val other = fixture()
        val job = AnalysisJob.create(fixture.noteId)
        job.markSucceeded("개요", "액션", "인사이트")
        analysisJobJpaRepository.saveAndFlush(job)

        val notes = service(fixture.workspaceId)

        assertThat(notes).hasSize(1)
        assertThat(notes[0].noteId).isEqualTo(fixture.noteId)
        assertThat(notes[0].hasAnalysis).isTrue()
        assertThat(notes.map { it.noteId }).doesNotContain(other.noteId)
    }

    @Test
    fun `성공한 분석이 없으면 hasAnalysis가 false다`() {
        val fixture = fixture()
        analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(fixture.noteId))

        val notes = service(fixture.workspaceId)

        assertThat(notes).hasSize(1)
        assertThat(notes[0].hasAnalysis).isFalse()
    }
}
