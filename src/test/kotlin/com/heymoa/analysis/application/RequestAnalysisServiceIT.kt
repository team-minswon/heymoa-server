package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisInProgressException
import com.heymoa.analysis.application.exception.MeetingNotEndedException
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.UUID

class RequestAnalysisServiceIT(
    private val service: RequestAnalysisService,
    private val endMeetingService: EndMeetingService,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `종료된 회의에서 진행 중 잡이 없으면 새 잡을 생성한다`() {
        val fixture = saveFixture()
        startAndPause(fixture)
        val first = endMeetingService(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))
        // FAILED 전이는 APP-72에서 추가되므로, 여기서는 잡을 삭제해 '진행 중 잡 없음' 상태를 만든다
        analysisJobJpaRepository.deleteById(first.analysisId)

        val result = service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(result.status).isEqualTo(AnalysisJobStatus.PENDING)
        assertThat(result.analysisId).isNotEqualTo(first.analysisId)
    }

    @Test
    fun `회의가 종료되지 않았으면 거부한다`() {
        val fixture = saveFixture()

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingNotEndedException::class.java)
    }

    @Test
    fun `진행 중인 잡이 있으면 거부한다`() {
        val fixture = saveFixture()
        startAndPause(fixture)
        endMeetingService(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(AnalysisInProgressException::class.java)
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

    private fun startAndPause(fixture: Fixture) {
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.pauseMeeting()
        noteJpaRepository.saveAndFlush(fixture.note)
    }
}
