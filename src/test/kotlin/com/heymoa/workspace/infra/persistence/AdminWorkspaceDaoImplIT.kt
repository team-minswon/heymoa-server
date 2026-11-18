package com.heymoa.workspace.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.AdminWorkspaceDao
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit

class AdminWorkspaceDaoImplIT(
    private val dao: AdminWorkspaceDao,
    private val fixtures: Fixtures,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    private val base = Instant.parse("2026-11-01T00:00:00Z")

    private fun at(hours: Long) = base.plus(hours, ChronoUnit.HOURS)

    private fun workspaceAt(name: String, hours: Long): String = requireNotNull(fixtures.workspace(name).id).also {
        jdbcTemplate.update("UPDATE workspaces SET created_at = ? WHERE id = ?", Timestamp.from(at(hours)), it)
    }

    private fun joinedAt(workspaceId: String, userId: String, hours: Long) {
        jdbcTemplate.update(
            "UPDATE workspace_members SET created_at = ? WHERE workspace_id = ? AND user_id = ?",
            Timestamp.from(at(hours)),
            workspaceId,
            userId,
        )
    }

    @Test
    fun `생성 최신순으로 한 쪽씩 읽고 커서로 이어 읽는다`() {
        val oldest = workspaceAt("가장 오래된 공간", 1)
        val middle = workspaceAt("중간 공간", 2)
        val newest = workspaceAt("가장 새 공간", 3)

        val first = dao.findPage(null, null, 2)
        assertThat(first.map { it.workspaceId }).containsExactly(newest, middle)
        assertThat(first.first().name).isEqualTo("가장 새 공간")
        assertThat(first.first().createdAt).isEqualTo(at(3))

        val second = dao.findPage(first.last().createdAt, first.last().workspaceId, 2)
        assertThat(second.map { it.workspaceId }).containsExactly(oldest)
    }

    @Test
    fun `생성 시각이 같으면 id 가 큰 쪽이 먼저고 커서가 둘을 가른다`() {
        val a = workspaceAt("공간 A", 5)
        val b = workspaceAt("공간 B", 5)
        val (high, low) = listOf(a, b).sortedDescending()

        assertThat(dao.findPage(null, null, 10).map { it.workspaceId }).containsExactly(high, low)
        assertThat(dao.findPage(at(5), high, 10).map { it.workspaceId }).containsExactly(low)
    }

    @Test
    fun `삭제 중인 워크스페이스는 뺀다`() {
        val alive = workspaceAt("살아 있는 공간", 1)
        val deleting = workspaceAt("삭제 중인 공간", 2)
        jdbcTemplate.update("UPDATE workspaces SET status = 'DELETING', deleting_since = now() WHERE id = ?", deleting)

        assertThat(dao.findPage(null, null, 10).map { it.workspaceId }).containsExactly(alive)
    }

    @Test
    fun `멤버는 여러 워크스페이스를 한 번에 참여 순으로 읽고 탈퇴한 사용자는 뺀다`() {
        val first = fixtures.workspace("첫 공간")
        val second = fixtures.workspace("둘째 공간")
        val firstId = requireNotNull(first.id)
        val secondId = requireNotNull(second.id)
        val admin = fixtures.user("관리자", "admin@example.com")
        val member = fixtures.user("멤버", "member@example.com")
        val gone = fixtures.user("탈퇴", "gone@example.com")
        fixtures.member(first, member, WorkspaceMemberRole.MEMBER)
        fixtures.member(first, admin, WorkspaceMemberRole.ADMIN)
        fixtures.member(first, gone, WorkspaceMemberRole.MEMBER)
        fixtures.member(second, member, WorkspaceMemberRole.ADMIN)
        joinedAt(firstId, requireNotNull(admin.id), 1)
        joinedAt(firstId, requireNotNull(member.id), 2)
        joinedAt(firstId, requireNotNull(gone.id), 3)
        joinedAt(secondId, requireNotNull(member.id), 4)
        jdbcTemplate.update("UPDATE users SET deleted_at = now() WHERE id = ?", gone.id)

        val members = dao.findMembers(listOf(firstId, secondId)).groupBy { it.workspaceId }

        assertThat(
            members.getValue(firstId).map {
                it.email
            },
        ).containsExactly("admin@example.com", "member@example.com")
        assertThat(members.getValue(firstId).first())
            .extracting("userId", "name", "role", "joinedAt")
            .containsExactly(admin.id, "관리자", WorkspaceMemberRole.ADMIN, at(1))
        assertThat(members.getValue(secondId).map { it.userId }).containsExactly(member.id)
        assertThat(members.getValue(secondId).single().role).isEqualTo(WorkspaceMemberRole.ADMIN)
    }

    @Test
    fun `워크스페이스가 없으면 멤버 질의를 보내지 않고 빈 목록이다`() {
        assertThat(dao.findMembers(emptyList())).isEmpty()
    }
}
