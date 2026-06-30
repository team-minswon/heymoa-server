package com.realillust.analysis.infra.persistence

import com.realillust.analysis.application.AnalysisJobRepository
import com.realillust.analysis.domain.AnalysisJob
import com.realillust.analysis.domain.AnalysisJobStatus
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class AnalysisJobRepositoryImpl(private val analysisJobJpaRepository: AnalysisJobJpaRepository) :
    AnalysisJobRepository {
    override fun save(job: AnalysisJob): AnalysisJob = analysisJobJpaRepository.save(job)

    override fun findDue(limit: Int, now: Instant): List<AnalysisJob> =
        analysisJobJpaRepository
            .findByStatusAndAvailableAtLessThanEqualOrderByAvailableAtAsc(AnalysisJobStatus.AVAILABLE, now)
            .take(limit)
}
