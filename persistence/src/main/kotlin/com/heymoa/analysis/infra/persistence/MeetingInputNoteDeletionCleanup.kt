package com.heymoa.analysis.infra.persistence

import com.heymoa.note.application.NoteDeletionCleanup
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository

@Repository
class MeetingInputNoteDeletionCleanup(private val entityManager: EntityManager) : NoteDeletionCleanup {
    override fun deleteReferences(noteId: String, projectId: String, requestedBy: String) {
        entityManager.createNativeQuery(
            """
            UPDATE meeting_analysis_requests r
            SET invalidated_by_note_id = :noteId,
                callback_body = jsonb_set(r.callback_body::jsonb, '{regions}', (
                    SELECT jsonb_agg(CASE WHEN jsonb_typeof(region->'result') = 'object' THEN
                        jsonb_set(region, '{result}', (region->'result') || COALESCE((
                            SELECT jsonb_object_agg(field.key, COALESCE((
                                SELECT jsonb_agg(link) FROM jsonb_array_elements(field.value) link
                                WHERE link #>> '{target,noteId}' IS DISTINCT FROM CAST(:noteId AS text)
                            ), '[]'::jsonb))
                            FROM jsonb_each(region->'result') field
                            WHERE field.key IN ('meetingLinks', 'conflicts', 'agendaLinks')
                                AND jsonb_typeof(field.value) = 'array'
                        ), '{}'::jsonb)) ELSE region END)
                    FROM jsonb_array_elements(r.callback_body::jsonb->'regions') region
                ))::text
            FROM notes n WHERE n.id = r.note_id AND n.project_id = :projectId AND r.note_id <> :noteId
                AND r.kind = 'ANALYSIS' AND r.callback_body IS NOT NULL
                AND jsonb_path_exists(r.callback_body::jsonb, '$.**.target.noteId ? (@ == ${'$'}deleted)',
                    jsonb_build_object('deleted', CAST(:noteId AS text)))
            """.trimIndent(),
        ).setParameter("noteId", noteId).setParameter("projectId", projectId).executeUpdate()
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
