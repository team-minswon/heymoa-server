package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisJobQueryDao
import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.application.dto.QAnalysisResultView
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.QAnalysisJob.Companion.analysisJob
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class AnalysisJobQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AnalysisJobQueryDao {
    private val resultView = QAnalysisResultView(
        analysisJob.id,
        analysisJob.noteId,
        analysisJob.status,
        analysisJob.overview,
        analysisJob.actionItems,
        analysisJob.insights,
        analysisJob.errorCode,
        analysisJob.errorMessage,
    )

    override fun findLatestResultByNoteId(noteId: String): AnalysisResultView? = queryFactory
        .select(resultView)
        .from(analysisJob)
        .where(analysisJob.noteId.eq(noteId))
        .orderBy(analysisJob.createdAt.desc(), analysisJob.id.desc())
        .fetchFirst()

    override fun findLatestSucceededResultByNoteId(noteId: String): AnalysisResultView? = queryFactory
        .select(resultView)
        .from(analysisJob)
        .where(analysisJob.noteId.eq(noteId), analysisJob.status.eq(AnalysisJobStatus.SUCCEEDED))
        .orderBy(analysisJob.createdAt.desc(), analysisJob.id.desc())
        .fetchFirst()
}
