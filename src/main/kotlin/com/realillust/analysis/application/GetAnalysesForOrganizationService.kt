package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisListFilter
import com.realillust.analysis.application.dto.AnalysisListItemResult
import com.realillust.common.application.pagination.PageResult
import com.realillust.organization.application.OrganizationAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAnalysesForOrganizationService(
    private val organizationAccessHandler: OrganizationAccessHandler,
    private val analysisQueryDao: AnalysisQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: Long,
        organizationPublicId: String,
        filter: AnalysisListFilter,
        cursor: Long?,
        limit: Int,
    ): PageResult<AnalysisListItemResult> {
        val organization = organizationAccessHandler.requireMember(
            userId = userId,
            organizationPublicId = organizationPublicId,
        )
        val items = analysisQueryDao.findAnalysisListItems(
            organizationId = organization.id,
            filter = filter,
            cursor = cursor,
            limitPlusOne = limit + 1,
        )

        return PageResult.from(items, limit) { it.cursorId }
    }
}
