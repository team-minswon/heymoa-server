package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceDeletionStorePort
import com.heymoa.workspace.application.WorkspaceDeletionStorePort.DeletingStats
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

/**
 * 워크스페이스 삭제가 다른 도메인의 표를 읽고 지우는 SQL(PRO-69, APP-1380). 원칙은 docs 「연관관계·삭제 원칙」이다 — 애그리거트
 * 안 자식은 FK CASCADE, 애그리거트 사이는 여기서 순서대로 지우고 DB 밖(ai·S3)은 부르는 쪽의 아웃박스가 맡는다.
 *
 * [purge] 의 순서(노트는 이미 노트마다 지웠다):
 * 1. 데스크톱 인증 흐름(FK 없이 워크스페이스 id 를 든다)
 * 2. 외부 에이전트 위임 — 바뀐 refresh·OAuth 인가 기록(FK 없음) → 자격·사용 내역 → 위임
 * 3. 도구 연동(개인 채팅은 부르는 쪽이 `AgentChatPurgePort` 로 먼저 지운다, APP-1415)
 * 4. 프로젝트에 남은 확정 검토본(노트 삭제가 note_id 를 끊고 남긴 승인 노드) — 승인 기록을 NO ACTION 으로 가리켜 먼저 지운다
 * 5. 프로젝트(할 일·관계·승인·분석 요청·요약은 CASCADE), 워크스페이스 행(멤버·초대·용어·게스트는 CASCADE)
 *
 * 남기는 것: 그 워크스페이스의 알림 행(PRO-67 결정, 사용자 것), 사용자 행.
 */
@Repository
class WorkspaceDeletionStore(private val entityManager: EntityManager) : WorkspaceDeletionStorePort {
    override fun hasOpenRecording(workspaceId: String): Boolean = exists(
        """
        SELECT EXISTS (SELECT 1 FROM transcription_sessions s JOIN notes n ON n.id = s.note_id
            JOIN projects p ON p.id = n.project_id
            WHERE p.workspace_id = :id AND s.status IN ('READY', 'ACTIVE'))
        """,
        workspaceId,
    )

    override fun hasOpenRecordingBy(userId: String): Boolean = exists(
        "SELECT EXISTS (SELECT 1 FROM transcription_sessions WHERE started_by_user_id = :id AND status IN ('READY', 'ACTIVE'))",
        userId,
    )

    override fun hasOpenRecordingBy(userId: String, workspaceId: String): Boolean = entityManager.createNativeQuery(
        """
        SELECT EXISTS (SELECT 1 FROM transcription_sessions s JOIN notes n ON n.id = s.note_id
            JOIN projects p ON p.id = n.project_id
            WHERE s.started_by_user_id = :userId AND p.workspace_id = :workspaceId AND s.status IN ('READY', 'ACTIVE'))
        """.trimIndent(),
        Boolean::class.java,
    ).setParameter("userId", userId).setParameter("workspaceId", workspaceId).singleResult == true

    override fun cancelPausedMeetingFollowups(workspaceId: String): Int = update(
        """
        DELETE FROM paused_meeting_followups f USING notes n, projects p
        WHERE f.note_id = n.id AND n.project_id = p.id AND p.workspace_id = :id
        """,
        workspaceId,
    )

    override fun lockProjectIds(workspaceId: String): List<String> = ids(
        "SELECT id FROM projects WHERE workspace_id = :id ORDER BY id FOR UPDATE",
        workspaceId,
    )

    override fun hasNotes(workspaceId: String): Boolean = exists(
        "SELECT EXISTS (SELECT 1 FROM notes n JOIN projects p ON p.id = n.project_id WHERE p.workspace_id = :id)",
        workspaceId,
    )

    override fun purge(workspaceId: String) {
        update("DELETE FROM desktop_auth_flows WHERE workspace_id = :id", workspaceId)
        val authorizations = """
            SELECT c.oauth_authorization_id FROM agent_credentials c JOIN agent_delegations d ON d.id = c.delegation_id
            WHERE d.workspace_id = :id AND c.oauth_authorization_id IS NOT NULL
        """
        update(
            "DELETE FROM agent_oauth_retired_refresh_tokens WHERE authorization_id IN ($authorizations)",
            workspaceId,
        )
        update("DELETE FROM oauth2_authorization WHERE id IN ($authorizations)", workspaceId)
        val delegations = "SELECT id FROM agent_delegations WHERE workspace_id = :id"
        update("DELETE FROM agent_credentials WHERE delegation_id IN ($delegations)", workspaceId)
        update("DELETE FROM agent_delegation_usages WHERE delegation_id IN ($delegations)", workspaceId)
        update("DELETE FROM agent_delegations WHERE workspace_id = :id", workspaceId)
        update("DELETE FROM tool_connections WHERE workspace_id = :id", workspaceId)
        update(
            """
            DELETE FROM meeting_reviews r USING meeting_approvals a, projects p
            WHERE r.approval_id = a.id AND a.project_id = p.id AND p.workspace_id = :id
            """,
            workspaceId,
        )
        update("DELETE FROM projects WHERE workspace_id = :id", workspaceId)
        update("DELETE FROM workspaces WHERE id = :id", workspaceId)
    }

    override fun stalledDeletions(since: Instant): List<String> = entityManager.createNativeQuery(
        """
        SELECT w.id FROM workspaces w
        WHERE w.status = 'DELETING' AND w.deleting_since < :since
            AND NOT EXISTS (SELECT 1 FROM outbox_events o
                WHERE o.event_type = 'WORKSPACE_DELETED' AND o.aggregate_id = w.id AND o.status = 'PENDING')
        ORDER BY w.deleting_since
        """.trimIndent(),
        String::class.java,
    ).setParameter("since", Timestamp.from(since)).resultList.map { it as String }

    override fun deletingStats(): DeletingStats {
        val row = entityManager.createNativeQuery(
            "SELECT count(*), min(deleting_since) FROM workspaces WHERE status = 'DELETING'",
        ).singleResult as Array<*>
        val oldest = when (val value = row[1]) {
            null -> null
            is Instant -> value
            is Timestamp -> value.toInstant()
            is java.time.OffsetDateTime -> value.toInstant()
            else -> error("알 수 없는 시각 형식: ${value.javaClass}")
        }
        return DeletingStats((row[0] as Number).toLong(), oldest)
    }

    private fun exists(sql: String, id: String): Boolean =
        entityManager.createNativeQuery(sql.trimIndent(), Boolean::class.java).setParameter("id", id).singleResult ==
            true

    private fun ids(sql: String, id: String): List<String> =
        entityManager.createNativeQuery(sql.trimIndent(), String::class.java).setParameter("id", id).resultList
            .map { it as String }

    private fun update(sql: String, id: String): Int =
        entityManager.createNativeQuery(sql.trimIndent()).setParameter("id", id).executeUpdate()
}
