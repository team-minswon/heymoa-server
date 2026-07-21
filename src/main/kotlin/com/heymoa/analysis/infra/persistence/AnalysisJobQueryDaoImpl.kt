package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisJobQueryDao
import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.application.dto.QAnalysisResultView
import com.heymoa.analysis.domain.QAnalysisJob.Companion.analysisJob
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class AnalysisJobQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AnalysisJobQueryDao {
    override fun findLatestResultByNoteId(noteId: String): AnalysisResultView? = queryFactory
        .select(
            QAnalysisResultView(
                analysisJob.id,
                analysisJob.noteId,
                analysisJob.status,
                analysisJob.overview,
                analysisJob.actionItems,
                analysisJob.insights,
                analysisJob.errorCode,
                analysisJob.errorMessage,
            ),
        )
        .from(analysisJob)
        .where(analysisJob.noteId.eq(noteId))
        .orderBy(analysisJob.createdAt.desc(), analysisJob.id.desc())
        .fetchFirst()
}
