package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisJobQueryDao
import com.heymoa.analysis.application.dto.AnalysisJobRow
import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.application.dto.MeetingItemRow
import com.heymoa.analysis.application.dto.QAnalysisJobRow
import com.heymoa.analysis.application.dto.QMeetingItemRow
import com.heymoa.analysis.application.dto.QMeetingItemSourceCandidateRow
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.analysis.domain.QAnalysisJob.Companion.analysisJob
import com.heymoa.analysis.domain.QMeetingItem.Companion.meetingItem
import com.heymoa.analysis.domain.QMeetingItemEvidence.Companion.meetingItemEvidence
import com.heymoa.analysis.domain.QMeetingItemSourceCandidate.Companion.meetingItemSourceCandidate
import com.heymoa.transcription.domain.QTranscriptSegment.Companion.transcriptSegment
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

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

    /**
     * 잡 1건과 항목이 두 쿼리로 나뉜다 — 생성자 프로젝션으로는 중첩 리스트를 못 만들기 때문이다.
     * 종료 전(PENDING·RUNNING)과 FAILED에는 항목이 있을 수 없으므로 두 번째 쿼리를 아예 안 쏜다.
     * 이 조회는 3초 폴링이 도는 화면이 부른다.
     */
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
            // 근거 0개 항목은 버리지 않고 칩 없이 남긴다 — left join이어야 그 항목이 살아남는다.
            .leftJoin(meetingItemEvidence).on(meetingItemEvidence.meetingItemId.eq(meetingItem.id))
            .leftJoin(transcriptSegment).on(transcriptSegment.id.eq(meetingItemEvidence.transcriptSegmentId))
            .where(meetingItem.analysisId.eq(analysisId))
            .orderBy(meetingItem.position.asc(), meetingItem.id.asc(), meetingItemEvidence.position.asc())
            .fetch()

        val sourcesByItem = queryFactory
            .select(
                QMeetingItemSourceCandidateRow(
                    meetingItemSourceCandidate.meetingItemId,
                    meetingItemSourceCandidate.candidateId,
                    meetingItemSourceCandidate.candidateRevision,
                ),
            )
            .from(meetingItemSourceCandidate)
            .join(meetingItem).on(meetingItem.id.eq(meetingItemSourceCandidate.meetingItemId))
            .where(meetingItem.analysisId.eq(analysisId))
            .orderBy(meetingItemSourceCandidate.meetingItemId.asc(), meetingItemSourceCandidate.position.asc())
            .fetch()
            .groupBy(
                { it.meetingItemId },
                { AnalysisResultView.SourceCandidate(it.candidateId, it.candidateRevision) },
            )

        val itemsByKind = rows.groupBy { it.kind }
        // 섹션 순서는 서버가 고정한다. 없는 kind도 빈 items로 내려 웹이 kind로 쪼개지 않게 한다.
        return MeetingItemKind.entries.map { kind ->
            AnalysisResultView.Section(kind, itemsByKind[kind].orEmpty().toItems(sourcesByItem))
        }
    }

    private fun List<MeetingItemRow>.toItems(
        sourcesByItem: Map<String, List<AnalysisResultView.SourceCandidate>>,
    ): List<AnalysisResultView.Item> = groupBy { it.itemId }
        .map { (itemId, rows) ->
            AnalysisResultView.Item(
                itemId = itemId,
                content = rows.first().content,
                evidence = rows.mapNotNull { row ->
                    row.segmentId?.let {
                        AnalysisResultView.Evidence(it, row.segmentText.orEmpty(), row.segmentStartedAtMs ?: 0)
                    }
                },
                sourceCandidates = sourcesByItem[itemId].orEmpty(),
            )
        }
}
