package com.realillust.analysis.infra.persistence

import com.querydsl.core.BooleanBuilder
import com.querydsl.jpa.impl.JPAQueryFactory
import com.realillust.analysis.application.AnalysisQueryDao
import com.realillust.analysis.application.dto.AnalysisListFilter
import com.realillust.analysis.application.dto.AnalysisListItemResult
import com.realillust.analysis.application.dto.QAnalysisListItemResult
import com.realillust.analysis.domain.QAnalysis.Companion.analysis
import org.springframework.stereotype.Repository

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
}
