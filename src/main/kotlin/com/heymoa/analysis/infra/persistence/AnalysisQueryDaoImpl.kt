package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisQueryDao
import com.heymoa.analysis.application.dto.AnalysisListFilter
import com.heymoa.analysis.application.dto.AnalysisListItemResult
import com.heymoa.analysis.application.dto.QAnalysisListItemResult
import com.heymoa.analysis.application.dto.QUsageSummaryResult
import com.heymoa.analysis.application.dto.UsageSummaryResult
import com.heymoa.analysis.domain.QAnalysis.Companion.analysis
import com.heymoa.analysis.domain.QUsagePeriod.Companion.usagePeriod
import com.querydsl.core.BooleanBuilder
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class AnalysisQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AnalysisQueryDao {
    override fun findAnalysisListItems(
        organizationId: Long,
        filter: AnalysisListFilter,
        cursor: Long?,
        limitPlusOne: Int,
    ): List<AnalysisListItemResult> {
        val where = BooleanBuilder()
            .and(analysis.organizationId.eq(organizationId))

        cursor?.let { where.and(analysis.id.lt(it)) }
        filter.status?.let { where.and(analysis.status.eq(it)) }
        filter.apiKeyId?.let { where.and(analysis.apiKeyId.eq(it)) }
        filter.createdFrom?.let { where.and(analysis.createdAt.goe(it)) }
        filter.createdTo?.let { where.and(analysis.createdAt.lt(it)) }

        return queryFactory
            .select(
                QAnalysisListItemResult(
                    analysis.id,
                    analysis.publicId,
                    analysis.status,
                    analysis.source,
                    analysis.apiKeyId,
                    analysis.createdAt,
                    analysis.updatedAt,
                ),
            )
            .from(analysis)
            .where(where)
            .orderBy(analysis.id.desc())
            .limit(limitPlusOne.toLong())
            .fetch()
    }

    override fun findUsageSummary(
        organizationId: Long,
        periodStart: Instant,
        periodEnd: Instant,
    ): UsageSummaryResult? = queryFactory
        .select(
            QUsageSummaryResult(
                usagePeriod.periodStart,
                usagePeriod.periodEnd,
                usagePeriod.limitCount,
                usagePeriod.usedCount,
                usagePeriod.reservedCount,
            ),
        )
        .from(usagePeriod)
        .where(
            usagePeriod.organizationId.eq(organizationId),
            usagePeriod.periodStart.eq(periodStart),
            usagePeriod.periodEnd.eq(periodEnd),
        )
        .fetchOne()
}
