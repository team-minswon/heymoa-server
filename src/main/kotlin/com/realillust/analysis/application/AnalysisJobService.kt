package com.realillust.analysis.application

import com.realillust.analysis.domain.AnalysisJob
import com.realillust.analysis.domain.AnalysisJobStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

@Service
class AnalysisJobService(
    private val analysisJobRepository: AnalysisJobRepository,
    private val clock: Clock,
) {
    @Transactional
    fun create(analysisId: Long): AnalysisJob = analysisJobRepository.save(
        AnalysisJob(
            analysisId = analysisId,
            status = AnalysisJobStatus.AVAILABLE,
            attempts = 0,
            availableAt = Instant.now(clock),
        ),
    )

    @Transactional
    fun processDueJobs(limit: Int): Int {
        val now = Instant.now(clock)
        return analysisJobRepository.findDue(limit, now).onEach {
            it.markProcessing(now, WORKER_ID)
        }.size
    }

    companion object {
        private const val WORKER_ID = "analysis-job-scheduler"
    }
}
