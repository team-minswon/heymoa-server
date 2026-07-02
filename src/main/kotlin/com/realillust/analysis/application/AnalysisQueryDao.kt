package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisListFilter
import com.realillust.analysis.application.dto.AnalysisListItemResult

interface AnalysisQueryDao {
    fun findAnalysisListItems(
        organizationId: Long,
        filter: AnalysisListFilter,
        cursor: Long?,
        limitPlusOne: Int,
    ): List<AnalysisListItemResult>
}
