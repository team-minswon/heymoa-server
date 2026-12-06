package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceDeletionStorePort
import com.heymoa.workspace.application.WorkspaceDeletionStorePort.DeletingStats
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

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
        // projects CASCADE 는 meeting_approvals 를 project_tasks 보다 먼저 지워 approval_id FK(NO ACTION)에 걸린다
        update(
            """
            DELETE FROM project_task_revisions r USING project_tasks t, projects p
            WHERE r.task_id = t.id AND t.project_id = p.id AND p.workspace_id = :id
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
