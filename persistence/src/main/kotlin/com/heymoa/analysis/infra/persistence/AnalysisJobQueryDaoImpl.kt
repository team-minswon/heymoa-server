package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisJobQueryDao
import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.MeetingItemKind
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.analysis.infra.persistence.QAnalysisJobEntity.Companion.analysisJobEntity as analysisJob
import com.heymoa.analysis.infra.persistence.QMeetingItemEntity.Companion.meetingItemEntity as meetingItem
import com.heymoa.analysis.infra.persistence.QMeetingItemEvidenceEntity.Companion.meetingItemEvidenceEntity as meetingItemEvidence
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

@Repository
class AnalysisJobQueryDaoImpl(private val queryFactory: JPAQueryFactory) : AnalysisJobQueryDao {
    private val jobRow = QAnalysisJobRow(
        analysisJob.id,
        analysisJob.noteId,
        analysisJob.status,
        analysisJob.errorCode,
        analysisJob.errorMessage,
    )

    override fun findLatestResultByNoteId(noteId: String): AnalysisResultView? = queryFactory
        .select(jobRow)
        .from(analysisJob)
        .where(analysisJob.noteId.eq(noteId))
        .orderBy(analysisJob.createdAt.desc(), analysisJob.id.desc())
        .fetchFirst()
        ?.toView()

    override fun findLatestSucceededResultByNoteId(noteId: String): AnalysisResultView? = queryFactory
        .select(jobRow)
        .from(analysisJob)
        .where(analysisJob.noteId.eq(noteId), analysisJob.status.eq(AnalysisJobStatus.SUCCEEDED))
        .orderBy(analysisJob.createdAt.desc(), analysisJob.id.desc())
        .fetchFirst()
        ?.toView()

    /** 잡과 항목을 두 쿼리로 나눕니다. 생성자 프로젝션으로는 중첩 리스트를 못 만듭니다. */
    private fun AnalysisJobRow.toView(): AnalysisResultView = AnalysisResultView(
        analysisId = analysisId,
        noteId = noteId,
        status = status,
        sections = if (status == AnalysisJobStatus.SUCCEEDED) sectionsOf(analysisId) else emptyList(),
        errorCode = errorCode,
        errorMessage = errorMessage,
    )

    private fun sectionsOf(analysisId: String): List<AnalysisResultView.Section> {
        val rows = queryFactory
            .select(
                QMeetingItemRow(
                    meetingItem.id,
                    meetingItem.kind,
                    meetingItem.content,
                    transcriptSegment.id,
                    transcriptSegment.text,
                    transcriptSegment.startedAtMs,
                ),
            )
            .from(meetingItem)
            .leftJoin(meetingItemEvidence).on(meetingItemEvidence.meetingItemId.eq(meetingItem.id))
            .leftJoin(transcriptSegment).on(transcriptSegment.id.eq(meetingItemEvidence.transcriptSegmentId))
            .where(meetingItem.analysisId.eq(analysisId))
            .orderBy(meetingItem.position.asc(), meetingItem.id.asc(), meetingItemEvidence.position.asc())
            .fetch()

        val itemsByKind = rows.groupBy { it.kind }
        return MeetingItemKind.entries.map { kind ->
            AnalysisResultView.Section(kind, itemsByKind[kind].orEmpty().toItems())
        }
    }

    private fun List<MeetingItemRow>.toItems(): List<AnalysisResultView.Item> = groupBy { it.itemId }
        .map { (itemId, rows) ->
            AnalysisResultView.Item(
                itemId = itemId,
                content = rows.first().content,
                evidence = rows.mapNotNull { row ->
                    row.segmentId?.let {
                        AnalysisResultView.Evidence(it, row.segmentText.orEmpty(), row.segmentStartedAtMs ?: 0)
                    }
                },
            )
        }
}
