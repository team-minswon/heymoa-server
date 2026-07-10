package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.AnalysisStatus
import java.time.Instant

data class AnalysisListFilter(
    val status: AnalysisStatus? = null,
    val apiKeyId: Long? = null,
    val createdFrom: Instant? = null,
    val createdTo: Instant? = null,
)
