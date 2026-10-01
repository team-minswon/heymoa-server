package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectConceptSummaryQueryDao
import com.heymoa.project.application.dto.ProjectConceptSummaryView
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.ProjectSummaryContent
import com.heymoa.project.domain.ProjectSummaryGeneration
import com.heymoa.project.domain.ProjectSummarySuccess
import com.heymoa.project.domain.QProjectAnalysisRequest
import com.heymoa.project.domain.QProjectConceptSummary.Companion.projectConceptSummary
import com.heymoa.project.domain.QProjectSummaryStatement.Companion.projectSummaryStatement
import com.heymoa.project.domain.QProjectSummaryStatementSource
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class ProjectConceptSummaryQueryDaoImpl(private val query: JPAQueryFactory) : ProjectConceptSummaryQueryDao {
    override fun find(projectId: String): ProjectConceptSummaryView? {
        val s = projectConceptSummary
        val generating = QProjectAnalysisRequest("generating")
        val succeeded = QProjectAnalysisRequest("succeeded")
        val row = query.select(
            s.status, s.generationRequestId, s.generationErrorCode, s.generationUnavailableReason,
            generating.descriptionRevision, generating.approvalVersion, generating.createdAt,
            s.successRequestId, s.successResultVersion, s.successCriteria,
            succeeded.runId, succeeded.inputVersion, succeeded.descriptionRevision, succeeded.approvalVersion,
        ).from(s)
            .leftJoin(generating).on(generating.id.eq(s.generationRequestId))
            .leftJoin(succeeded).on(succeeded.id.eq(s.successRequestId))
            .where(s.projectId.eq(projectId)).fetchOne() ?: return null
        val generation = row.get(s.generationRequestId)?.let { id ->
            ProjectSummaryGeneration(
                id,
                requireNotNull(row.get(generating.descriptionRevision)),
                requireNotNull(row.get(generating.approvalVersion)),
                row.get(s.generationErrorCode),
                row.get(s.generationUnavailableReason),
            )
        }
        val success = row.get(s.successRequestId)?.let { id ->
            ProjectSummarySuccess(
                id,
                requireNotNull(row.get(succeeded.runId)),
                requireNotNull(row.get(succeeded.inputVersion)),
                requireNotNull(row.get(s.successResultVersion)),
                requireNotNull(row.get(succeeded.descriptionRevision)),
                requireNotNull(row.get(succeeded.approvalVersion)),
                ProjectSummaryContent(statements(id), requireNotNull(row.get(s.successCriteria)), null),
            )
        }
        return ProjectConceptSummaryView(
            requireNotNull(row.get(s.status)),
            generation,
            success,
            row.get(generating.createdAt),
        )
    }

    private fun statements(requestId: String): List<ProjectSummaryContent.Statement> {
        val st = projectSummaryStatement
        val src = QProjectSummaryStatementSource("src")
        val evidence = Expressions.stringPath("evidence")
        val evidenceIds = query.select(
            src.id,
            evidence,
        ).from(st).join(st.sourceRows, src).join(src.evidenceRows, evidence)
            .where(st.requestId.eq(requestId)).fetch()
            .groupBy({ requireNotNull(it.get(src.id)) }, { requireNotNull(it.get(evidence)) })
        val sources = query.select(st.id, src.id, src.type, src.revision, src.item.itemId, src.item.revision)
            .from(st).join(st.sourceRows, src).where(st.requestId.eq(requestId)).orderBy(src.id.asc()).fetch()
            .groupBy({ requireNotNull(it.get(st.id)) }) { row ->
                val sourceId = requireNotNull(row.get(src.id))
                ProjectSummaryContent.Source(
                    requireNotNull(row.get(src.type)),
                    row.get(src.revision),
                    row.get(src.item.itemId)?.let {
                        KnowledgeReference(it, requireNotNull(row.get(src.item.revision)))
                    },
                    evidenceIds[sourceId].orEmpty().sorted(),
                )
            }
        return query.select(st.id, st.section, st.title, st.explanation).from(st)
            .where(st.requestId.eq(requestId)).orderBy(st.id.asc()).fetch()
            .map { row ->
                ProjectSummaryContent.Statement(
                    requireNotNull(row.get(st.section)),
                    requireNotNull(row.get(st.title)),
                    requireNotNull(row.get(st.explanation)),
                    sources[requireNotNull(row.get(st.id))].orEmpty(),
                )
            }
    }
}
