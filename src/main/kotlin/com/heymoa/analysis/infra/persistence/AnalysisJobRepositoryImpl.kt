package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisJobRepository
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import org.springframework.data.domain.PageRequest
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class AnalysisJobRepositoryImpl(private val jpaRepository: AnalysisJobJpaRepository) : AnalysisJobRepository {
    override fun save(job: AnalysisJob): AnalysisJob = jpaRepository.save(job)

    override fun findById(id: String): AnalysisJob? = jpaRepository.findByIdOrNull(id)

    override fun findByIdForUpdate(id: String): AnalysisJob? = jpaRepository.findByIdForUpdate(id)

    override fun existsActiveByNoteId(noteId: String): Boolean = jpaRepository.existsByNoteIdAndStatusIn(
        noteId,
        ACTIVE_STATUSES,
    )

    override fun findStaleJobIds(threshold: Instant, limit: Int): List<String> =
        jpaRepository.findStaleJobIds(ACTIVE_STATUSES, threshold, PageRequest.of(0, limit))

    companion object {
        private val ACTIVE_STATUSES = listOf(AnalysisJobStatus.PENDING, AnalysisJobStatus.RUNNING)
    }
}
