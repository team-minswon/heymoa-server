package com.realillust.analysis.application

import com.realillust.analysis.domain.AnalysisJob
import java.time.Instant

interface AnalysisJobRepository {
    fun save(job: AnalysisJob): AnalysisJob
    fun findDue(limit: Int, now: Instant): List<AnalysisJob>
    fun findDueWithLock(limit: Int, now: Instant): List<AnalysisJob>
}
