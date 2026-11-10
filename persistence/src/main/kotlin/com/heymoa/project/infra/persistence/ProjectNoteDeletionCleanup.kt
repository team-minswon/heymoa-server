package com.heymoa.project.infra.persistence

import com.heymoa.analysis.application.SpeakerAssigneeQueryDao
import com.heymoa.note.application.NoteDeletionCleanup
import com.heymoa.note.application.NoteParticipantRepository
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository

@Repository
class ProjectNoteDeletionCleanup(
    private val entityManager: EntityManager,
    private val speakers: SpeakerAssigneeQueryDao,
    private val participants: NoteParticipantRepository,
) : NoteDeletionCleanup {
    override fun deleteReferences(noteId: String, projectId: String, requestedBy: String) {
        preservePeople(noteId)
        // 프로젝트 → 회의 잠금을 잡은 뒤입니다.
        val approved = entityManager.createNativeQuery(
            "SELECT EXISTS (SELECT 1 FROM meeting_approvals WHERE note_id = :noteId)",
            Boolean::class.java,
        ).setParameter("noteId", noteId).singleResult == true
        if (approved) {
            // 요약 생성은 멈췄고 코드도 걷었지만(APP-1541) 표와 옛 행은 남아 있습니다. 요청 스냅샷에도 삭제할 회의 내용이
            // 있으므로 결과와 요청을 함께 걷습니다. 표를 지우는 마이그레이션이 나가면 이 두 줄도 같이 지웁니다.
            update("DELETE FROM project_concept_summaries WHERE project_id = :projectId", "projectId", projectId)
            update("DELETE FROM project_analysis_requests WHERE project_id = :projectId", "projectId", projectId)
        }
        entityManager.createNativeQuery(
            """
            INSERT INTO project_knowledge_deletion_changes (project_id, item_id, approval_version, ended)
            SELECT :projectId, changes.item_id, p.approval_version + 1, changes.ended
            FROM projects p CROSS JOIN (
                SELECT i.item_id, i.ended_at IS NOT NULL AS ended FROM meeting_review_items i
                JOIN meeting_reviews r ON r.id = i.review_id
                WHERE r.note_id = :noteId AND r.approval_id IS NOT NULL AND i.included AND i.kind <> 'ACTION_ITEM'
                    AND (i.kind <> 'DECISION' OR i.project_selected)
                UNION
                SELECT i.item_id, true FROM meeting_review_items i
                JOIN meeting_approvals a ON a.id = i.ended_by_approval_id WHERE a.note_id = :noteId
                UNION
                SELECT i.task_id, false FROM meeting_review_items i
                JOIN meeting_reviews r ON r.id = i.review_id WHERE r.note_id = :noteId AND i.task_id IS NOT NULL
                UNION
                SELECT t.id, false FROM project_tasks t
                WHERE t.assignee_type = 'SPEAKER_LABEL' AND t.assignee_id = :noteId
            ) changes WHERE p.id = :projectId
            ON CONFLICT (project_id, item_id) DO UPDATE
            SET approval_version = EXCLUDED.approval_version, ended = EXCLUDED.ended
            """.trimIndent(),
        ).setParameter("noteId", noteId).setParameter("projectId", projectId).executeUpdate()
        update(
            "UPDATE projects SET approval_version = approval_version + 1 WHERE id = :projectId",
            "projectId",
            projectId,
        )
        entityManager.refresh(entityManager.find(ProjectEntity::class.java, projectId))
        // 회의 라벨은 삭제 뒤 사람으로 해석할 수 없습니다. 독립한 할 일은 남기고 사라질 회의 참조만 비웁니다.
        update(
            """
            UPDATE project_tasks SET assignee_type = NULL, assignee_id = NULL, assignee_label = NULL
            WHERE assignee_type = 'SPEAKER_LABEL' AND assignee_id = :noteId
            """.trimIndent(),
            "noteId",
            noteId,
        )
        update(
            """
            UPDATE project_task_revisions SET assignee_type = NULL, assignee_id = NULL, assignee_label = NULL
            WHERE assignee_type = 'SPEAKER_LABEL' AND assignee_id = :noteId
            """.trimIndent(),
            "noteId",
            noteId,
        )
        // 항목 자체는 독립 자산입니다. 삭제 회의에서 나온 관계와 그 발화에만 연결된 근거는 끊습니다.
        update(
            """
            DELETE FROM knowledge_relations WHERE approval_id IN (
                SELECT id FROM meeting_approvals WHERE note_id = :noteId
            ) OR id IN (
                SELECT e.relation_id FROM knowledge_relation_evidence e
                JOIN transcript_segments s ON s.id = e.segment_id WHERE s.note_id = :noteId
            )
            """.trimIndent(),
            "noteId",
            noteId,
        )
        // 승계 노드는 그대로 둡니다. 회의에만 속한 항목은 검토본과 함께 지웁니다.
        update(
            """
            DELETE FROM meeting_review_items i USING meeting_reviews r
            WHERE i.review_id = r.id AND r.note_id = :noteId
                AND (r.approval_id IS NULL OR NOT i.included OR i.kind = 'ACTION_ITEM'
                    OR (i.kind = 'DECISION' AND NOT i.project_selected))
            """.trimIndent(),
            "noteId",
            noteId,
        )
        // 원래 명제·안건·화자 라벨은 회의 소유입니다. 독립 항목의 내용과 종료 상태만 남깁니다.
        update(
            """
            UPDATE meeting_review_items SET proposal_id = NULL, proposal_revision = NULL,
                topic_ordinal = NULL, topic_agenda_id = NULL,
                assignee_type = CASE WHEN assignee_type = 'SPEAKER_LABEL' THEN NULL ELSE assignee_type END,
                assignee_id = CASE WHEN assignee_type = 'SPEAKER_LABEL' THEN NULL ELSE assignee_id END,
                assignee_label = CASE WHEN assignee_type = 'SPEAKER_LABEL' THEN NULL ELSE assignee_label END
            WHERE review_id IN (SELECT id FROM meeting_reviews WHERE note_id = :noteId)
            """.trimIndent(),
            "noteId",
            noteId,
        )
        update(
            """
            DELETE FROM meeting_review_item_decisions
            WHERE item_id IN (SELECT i.item_id FROM meeting_review_items i
                JOIN meeting_reviews r ON r.id = i.review_id WHERE r.note_id = :noteId)
            """.trimIndent(),
            "noteId",
            noteId,
        )
        update("DELETE FROM meeting_reviews WHERE note_id = :noteId AND approval_id IS NULL", "noteId", noteId)
        // 확정 요청의 원문도 삭제 회의 참조를 포함합니다. 프로젝트 승인 식별자와 판만 보존합니다.
        update("UPDATE meeting_approvals SET request_body = '{}' WHERE note_id = :noteId", "noteId", noteId)
    }

    private fun update(sql: String, parameter: String, value: String) {
        entityManager.createNativeQuery(sql).setParameter(parameter, value).executeUpdate()
    }

    /** 조회에서 한 사람으로 풀리던 담당은 회의 라벨 출처를 지워도 같은 사람으로 유지합니다. */
    private fun preservePeople(noteId: String) {
        val labels = entityManager.createNativeQuery(
            """
            SELECT assignee_label FROM project_tasks WHERE assignee_type = 'SPEAKER_LABEL' AND assignee_id = :id
            UNION SELECT assignee_label FROM project_task_revisions
                WHERE assignee_type = 'SPEAKER_LABEL' AND assignee_id = :id
            UNION SELECT i.assignee_label FROM meeting_review_items i JOIN meeting_reviews r ON r.id = i.review_id
                WHERE r.note_id = :id AND i.assignee_type = 'SPEAKER_LABEL'
            """.trimIndent(),
            String::class.java,
        ).setParameter("id", noteId).resultList
        val effective = speakers.effectiveParticipants(labels.map { noteId to it as String })
        val ids = effective.values.mapNotNull { it.singleOrNull() }.toSet()
        val people = participants.findAllByIdIn(ids).associateBy { it.id }
        effective.forEach { (pair, candidates) ->
            val participant = candidates.singleOrNull()?.let { people[it] } ?: return@forEach
            val id = participant.userId ?: participant.guestId ?: return@forEach
            val type = if (participant.userId != null) "USER" else "GUEST"
            listOf("project_tasks", "project_task_revisions", "meeting_review_items").forEach { table ->
                entityManager.createNativeQuery(
                    "UPDATE $table SET assignee_type = :type, assignee_id = :person, assignee_label = NULL " +
                        "WHERE assignee_type = 'SPEAKER_LABEL' AND assignee_id = :note AND assignee_label = :label",
                ).setParameter("type", type).setParameter("person", id)
                    .setParameter("note", noteId).setParameter("label", pair.second).executeUpdate()
            }
        }
    }
}
