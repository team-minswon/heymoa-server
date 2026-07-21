package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisJobRepository
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class AnalysisJobRepositoryImpl(private val jpaRepository: AnalysisJobJpaRepository) : AnalysisJobRepository {
    override fun save(job: AnalysisJob): AnalysisJob = jpaRepository.save(job)

    override fun findById(id: String): AnalysisJob? = jpaRepository.findByIdOrNull(id)

    override fun findByIdForUpdate(id: String): AnalysisJob? = jpaRepository.findByIdForUpdate(id)

    override fun findLatestByNoteId(noteId: String): AnalysisJob? =
        jpaRepository.findTopByNoteIdOrderByCreatedAtDescIdDesc(noteId)

    override fun existsActiveByNoteId(noteId: String): Boolean = jpaRepository.existsByNoteIdAndStatusIn(
        noteId,
        listOf(AnalysisJobStatus.PENDING, AnalysisJobStatus.RUNNING),
    )
}
