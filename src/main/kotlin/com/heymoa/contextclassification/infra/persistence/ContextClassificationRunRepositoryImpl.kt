package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.ContextClassificationRunRepository
import com.heymoa.contextclassification.domain.ContextClassificationRun
import io.hypersistence.tsid.TSID
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class ContextClassificationRunRepositoryImpl(
    private val jpaRepository: ContextClassificationRunJpaRepository,
    private val entityManager: EntityManager,
) : ContextClassificationRunRepository {
    override fun insertInProgress(noteId: String, runKey: String, payloadHash: String) {
        val now = Instant.now()
        entityManager.createNativeQuery(
            """
            INSERT INTO context_classification_runs
              (id, run_key, note_id, payload_hash, status, applied_count,
               applied_semantic_unit_count, created_at, updated_at)
            VALUES (:id, :runKey, :noteId, :payloadHash, 'IN_PROGRESS', 0, 0, :createdAt, :updatedAt)
            ON CONFLICT (run_key) DO NOTHING
            """.trimIndent(),
        )
            .setParameter("id", TSID.Factory.getTsid().toString())
            .setParameter("runKey", runKey)
            .setParameter("noteId", noteId)
            .setParameter("payloadHash", payloadHash)
            .setParameter("createdAt", now)
            .setParameter("updatedAt", now)
            .executeUpdate()
        entityManager.clear()
    }

    override fun findByRunKey(runKey: String): ContextClassificationRun? = jpaRepository.findByRunKey(runKey)

    override fun findByRunKeyForUpdate(runKey: String): ContextClassificationRun? =
        jpaRepository.findByRunKeyForUpdate(runKey)

    override fun count(): Long = jpaRepository.count()
}
