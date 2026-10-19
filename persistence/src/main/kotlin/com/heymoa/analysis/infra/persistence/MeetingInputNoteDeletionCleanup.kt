package com.heymoa.analysis.infra.persistence

import com.heymoa.note.application.NoteDeletionCleanup
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository

/** 삭제 회의를 복사한 이전 입력은 비우고 이미 실행 중인 결과도 받지 않습니다. */
@Repository
class MeetingInputNoteDeletionCleanup(private val entityManager: EntityManager) : NoteDeletionCleanup {
    override fun deleteReferences(noteId: String, projectId: String, requestedBy: String) {
        entityManager.createNativeQuery(
            """
            UPDATE meeting_analysis_requests r
            SET invalidated_by_note_id = :noteId,
                request_body = jsonb_set(r.request_body::jsonb, '{inputs,priorNotes}',
                    COALESCE((SELECT jsonb_agg(prior) FROM jsonb_array_elements(
                        r.request_body::jsonb #> '{inputs,priorNotes}') prior
                        WHERE prior->>'noteId' <> :noteId), '[]'::jsonb))::text
            FROM notes n WHERE n.id = r.note_id AND n.project_id = :projectId AND r.note_id <> :noteId
                AND jsonb_path_exists(r.request_body::jsonb,
                    '$.inputs.priorNotes[*] ? (@.noteId == ${'$'}deleted)',
                    jsonb_build_object('deleted', CAST(:noteId AS text)))
            """.trimIndent(),
        ).setParameter("noteId", noteId).setParameter("projectId", projectId).executeUpdate()
    }
}
