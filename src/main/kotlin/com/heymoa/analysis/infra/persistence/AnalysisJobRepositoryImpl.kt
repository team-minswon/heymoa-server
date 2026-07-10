package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisJobRepository
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class AnalysisJobRepositoryImpl(private val analysisJobJpaRepository: AnalysisJobJpaRepository) :
    AnalysisJobRepository {
    override fun save(job: AnalysisJob): AnalysisJob = analysisJobJpaRepository.save(job)

    override fun findDue(limit: Int, now: Instant): List<AnalysisJob> = analysisJobJpaRepository
        .findByStatusAndAvailableAtLessThanEqualOrderByAvailableAtAsc(AnalysisJobStatus.AVAILABLE, now)
        .take(limit)

    override fun findDueWithLock(limit: Int, now: Instant): List<AnalysisJob> = analysisJobJpaRepository
        .findByStatusAndAvailableAtLessThanEqualOrderByAvailableAtAsc(
            AnalysisJobStatus.AVAILABLE,
            now,
            PageRequest.of(0, limit),
        )
}
