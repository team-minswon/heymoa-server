package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteDeletionCleanup
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import java.time.Clock

@Repository
class NoteMailDeletionCleanup(
    private val entityManager: EntityManager,
    private val events: OutboxEventRepository,
    private val clock: Clock,
) : NoteDeletionCleanup {
    override fun deleteReferences(noteId: String, projectId: String, requestedBy: String) {
        // 새 파일은 노트 접두어로 정리합니다. 예전의 임의 키는 행이 사라지기 전에 아웃박스에 보관합니다.
        val legacyKeys = entityManager.createNativeQuery(
            "SELECT object_key FROM note_share_mails WHERE note_id = :noteId AND object_key NOT LIKE :prefix",
            String::class.java,
        ).setParameter("noteId", noteId).setParameter("prefix", "share-mails/$noteId/%").resultList
        legacyKeys.forEach { key ->
            events.save(
                OutboxEvent.of(
                    eventType = NoteOutboxEvent.NOTE_SHARE_PDF_PURGE.name,
                    aggregateId = noteId,
                    payload = mapOf("objectKey" to key),
                    now = clock.instant(),
                ),
            )
        }
    }
}
