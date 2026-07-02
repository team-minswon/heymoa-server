package com.realillust.analysis.presentation.api.dto

import com.realillust.analysis.application.dto.AnalysisListFilter
import com.realillust.analysis.application.exception.AnalysisListInvalidFilterException
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.common.presentation.api.dto.PageParams
import java.time.Instant

data class GetAnalysesParams(
    val limit: Int = PageParams.DEFAULT_LIMIT,
    val cursor: Long? = null,
    val status: String? = null,
    val apiKeyId: Long? = null,
    val createdFrom: Instant? = null,
    val createdTo: Instant? = null,
) {
    fun pageParams(): PageParams = PageParams(limit = limit, cursor = cursor)

    fun toFilter(): AnalysisListFilter = AnalysisListFilter(
        status = parseStatus(),
        apiKeyId = apiKeyId,
        createdFrom = createdFrom,
        createdTo = createdTo,
    )

    private fun parseStatus(): AnalysisStatus? {
        val value = status?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { AnalysisStatus.valueOf(value.uppercase()) }
            .getOrElse { throw AnalysisListInvalidFilterException() }
    }
}
