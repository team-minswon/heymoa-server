package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.UUID

class GetLatestAnalysisServiceIT(
    private val service: GetLatestAnalysisService,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `PENDING 잡은 결과 필드가 null이다`() {
        val f = saveFixture()
        analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(requireNotNull(f.note.id)))

        val view = service(requireNotNull(f.user.id), requireNotNull(f.note.id))

        assertThat(view.status).isEqualTo(AnalysisJobStatus.PENDING)
        assertThat(view.overview).isNull()
    }

    @Test
    fun `SUCCEEDED 잡은 markdown 결과를 반환한다`() {
        val f = saveFixture()
        val job = AnalysisJob.create(requireNotNull(f.note.id))
        job.markSucceeded("# 개요", "- 액션", "- 인사이트")
        analysisJobJpaRepository.saveAndFlush(job)

        val view = service(requireNotNull(f.user.id), requireNotNull(f.note.id))

        assertThat(view.status).isEqualTo(AnalysisJobStatus.SUCCEEDED)
        assertThat(view.overview).isEqualTo("# 개요")
        assertThat(view.actionItems).isEqualTo("- 액션")
    }

    @Test
    fun `분석 이력이 없으면 예외를 던진다`() {
        val f = saveFixture()

        assertThatThrownBy { service(requireNotNull(f.user.id), requireNotNull(f.note.id)) }
            .isInstanceOf(AnalysisJobNotFoundException::class.java)
    }

    @Test
    fun `타 워크스페이스 멤버는 접근이 거부된다`() {
        val f = saveFixture()
        analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(requireNotNull(f.note.id)))
        val outsider = saveOutsiderUser()

        assertThatThrownBy { service(requireNotNull(outsider.id), requireNotNull(f.note.id)) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    private data class Fixture(val user: User, val note: Note)

    private fun saveFixture(): Fixture {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val user = userJpaRepository.saveAndFlush(
            User("테스트", "${UUID.randomUUID()}@example.com", null, requireNotNull(workspace.id)),
        )
        memberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), WorkspaceMemberRole.MEMBER),
        )
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        return Fixture(user, note)
    }

    private fun saveOutsiderUser(): User {
        val otherWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("타 워크스페이스"))
        return userJpaRepository.saveAndFlush(
            User("외부인", "${UUID.randomUUID()}@example.com", null, requireNotNull(otherWorkspace.id)),
        )
    }
}
