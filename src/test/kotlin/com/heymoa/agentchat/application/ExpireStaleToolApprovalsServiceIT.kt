package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import com.heymoa.agentchat.saveMemberWithNote
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Instant

class ExpireStaleToolApprovalsServiceIT(
    private val service: ExpireStaleToolApprovalsService,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val toolApprovalRepository: ToolApprovalRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `대기 상한을 넘긴 PENDING과 RESOLVING만 EXPIRED로 정리한다`() {
        // 프로세스가 배포·강제 종료로 죽어 relay의 finally 정리가 못 돈 잔존 승인의 안전망.
        // relay는 PENDING만 만료시키므로 claim된 RESOLVING의 유일한 정리 경로가 여기다.
        val userId = saveUserId()
        // approvalId는 13자 TSID다(AI 발급).
        val stale = "0K9GVJT2C4AS1"
        val fresh = "0K9GVJT2C4AS2"
        val resolvingStale = "0K9GVJT2C4AS3"
        val resolvingFresh = "0K9GVJT2C4AS4"
        val approvedId = "0K9GVJT2C4AS5"
        savePending(stale, userId)
        savePending(fresh, userId)
        savePending(resolvingStale, userId)
        savePending(resolvingFresh, userId)
        val approved = savePending(approvedId, userId)
        approved.resolve(ToolApprovalStatus.APPROVED)
        toolApprovalJpaRepository.saveAndFlush(approved)
        assertThat(toolApprovalRepository.claimForResolution(resolvingStale, staleBefore())).isTrue()
        assertThat(toolApprovalRepository.claimForResolution(resolvingFresh, staleBefore())).isTrue()
        backdate(stale)
        backdate(resolvingStale)
        backdate(approvedId)

        service()

        assertThat(statusOf(stale)).isEqualTo(ToolApprovalStatus.EXPIRED)
        assertThat(statusOf(resolvingStale)).isEqualTo(ToolApprovalStatus.EXPIRED)
        // 상한 내 PENDING은 아직 재개 가능한 승인이다 — 건드리면 진행 중인 대기를 죽인다.
        assertThat(statusOf(fresh)).isEqualTo(ToolApprovalStatus.PENDING)
        // 상한 내 RESOLVING은 중계가 진행 중이다 — 만료시키면 곧 올 resolved tee와 경합한다.
        assertThat(statusOf(resolvingFresh)).isEqualTo(ToolApprovalStatus.RESOLVING)
        // 이미 확정된 row는 상한을 넘겼어도 조건부 UPDATE라 되돌아가지 않는다.
        assertThat(statusOf(approvedId)).isEqualTo(ToolApprovalStatus.APPROVED)
    }

    /** claim의 대기 상한 인자 — 프로덕션 호출부(ToolApprovalResolutionHandler)와 같은 값. */
    private fun staleBefore(): Instant = Instant.now().minus(ToolApproval.WAIT_TIMEOUT)

    private fun savePending(approvalId: String, userId: String): ToolApproval = toolApprovalJpaRepository
        .saveAndFlush(ToolApproval.create(approvalId, CHAT_ID, userId, "linear.create_issue", null))

    private fun statusOf(approvalId: String): ToolApprovalStatus =
        requireNotNull(toolApprovalJpaRepository.findByIdOrNull(approvalId)).status

    /** createdAt은 @CreatedDate라 JPA로는 못 바꾼다. */
    private fun backdate(approvalId: String) {
        jdbcTemplate.update(
            "update agent_chat_approvals set created_at = ? where id = ?",
            Timestamp.from(Instant.now().minus(ToolApproval.WAIT_TIMEOUT).minusSeconds(1)),
            approvalId,
        )
    }

    private fun saveUserId(): String = saveMemberWithNote(
        workspaceJpaRepository,
        userJpaRepository,
        memberJpaRepository,
        projectJpaRepository,
        noteJpaRepository,
    ).userId

    companion object {
        // chat_id에는 FK가 없다(부모 테이블이 개인·공유 둘) — 13자리 형식만 맞으면 된다.
        private const val CHAT_ID = "0123456789abc"
    }
}
