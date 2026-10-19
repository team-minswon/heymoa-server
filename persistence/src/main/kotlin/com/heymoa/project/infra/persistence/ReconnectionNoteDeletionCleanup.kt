package com.heymoa.project.infra.persistence

import com.heymoa.analysis.infra.persistence.MeetingAnalysisRequestEntity
import com.heymoa.note.application.NoteDeletionCleanup
import com.heymoa.project.application.NoteDeletionReconnectionCodec
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository

/** 진행 중 입력은 무효화하고, 수락된 결과에서는 삭제 끝점만 제거해 다른 생존 그룹을 보존합니다. */
@Repository
class ReconnectionNoteDeletionCleanup(
    private val entityManager: EntityManager,
    private val codec: NoteDeletionReconnectionCodec,
) : NoteDeletionCleanup {
    override fun deleteReferences(noteId: String, projectId: String, requestedBy: String) {
        val affected = entityManager.createNativeQuery(
            """
            SELECT r.* FROM meeting_analysis_requests r JOIN notes n ON n.id = r.note_id
            WHERE n.project_id = :projectId AND r.kind = 'NOTE_DELETION_RECONNECTION'
                AND jsonb_path_exists(r.request_body::jsonb,
                    '$.meetings[*] ? (@.noteId == ${'$'}deleted)',
                    jsonb_build_object('deleted', CAST(:noteId AS text)))
            """.trimIndent(),
            MeetingAnalysisRequestEntity::class.java,
        ).setParameter("noteId", noteId).setParameter("projectId", projectId).resultList
        affected.forEach { raw ->
            val request = raw as MeetingAnalysisRequestEntity
            val input = codec.readInput(request.requestBody)
            val cleaned = input.copy(
                groups = input.groups.map { group ->
                    group.copy(
                        predecessors = group.predecessors.filterNot { it.noteId == noteId },
                        successors = group.successors.filterNot { it.noteId == noteId },
                    )
                },
                meetings = input.meetings.filterNot { it.noteId == noteId },
            )
            val result = request.callbackBody?.let(codec::readResult)?.let { result ->
                result.copy(
                    groups = result.groups.map { group ->
                        group.copy(
                            meetingLinks = group.meetingLinks.filterNot {
                                it.source.noteId == noteId || it.target.noteId == noteId
                            },
                            conflicts = group.conflicts.filterNot {
                                it.source.noteId == noteId || it.target.noteId == noteId
                            },
                            agendaLinks = group.agendaLinks.filterNot {
                                it.source.noteId == noteId || it.target.noteId == noteId
                            },
                        )
                    },
                )
            }
            entityManager.createNativeQuery(
                "UPDATE meeting_analysis_requests SET invalidated_by_note_id = :note, " +
                    "request_body = :body, callback_body = :result, note_id = :owner WHERE id = :id",
            ).setParameter("note", noteId).setParameter("body", codec.writeInput(cleaned))
                .setParameter("result", result?.let(codec::writeResult))
                .setParameter("owner", cleaned.meetings.firstOrNull()?.noteId ?: request.noteId)
                .setParameter("id", request.id).executeUpdate()
        }
    }
}
