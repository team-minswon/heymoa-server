package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSuggestions
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.analysis.domain.MeetingReviewItem
import org.springframework.stereotype.Component

/**
 * 검토 항목에 붙는 분석 제안. 표로 풀지 않고 최신 분석 요청의 성공 콜백 원문을 읽어 검토 항목의 원장 명제에 붙입니다.
 * 요청 뒤 명제 판이 올라도 같은 명제면 붙도록 판 없이 명제 ID 로 맞춥니다. 사람이 추가한 항목은 원장 명제가 없어 제안이 없습니다.
 */
@Component
class MeetingReviewSuggestionHandler(
    private val requests: MeetingAnalysisRequestRepository,
    private val results: MeetingRelationsResultReader,
) {
    /** 노트의 최신 RELATIONS · ITEM_ENRICHMENT 결과로 [suggestionsOf] 를 계산합니다. 성공한 영역이 없으면 그 제안이 없습니다. */
    fun suggestions(noteId: String, items: List<MeetingReviewItem>): Map<String, MeetingReviewSuggestions> {
        val relations = requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.RELATIONS)
            ?.callbackBody?.let(results::relations)
        val enrichment = requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.ITEM_ENRICHMENT)
            ?.callbackBody?.let(results::enrichment)
        return suggestionsOf(relations, items, enrichment)
    }

    /**
     * 제안이 있는 검토 항목만 담습니다. 대체는 끝내자는(endsTarget) 제안 관계, 할 일 변경은 그 명제에서 온 변경 제안, 담당 · 기한은
     * 그 할 일 명제의 판정입니다. 이미 읽은 결과로 도는 계산이라 확정은 확정 근거가 읽은 결과를 넘깁니다.
     */
    fun suggestionsOf(
        result: MeetingRelationsResult?,
        items: List<MeetingReviewItem>,
        enrichment: MeetingItemEnrichmentResult? = null,
    ): Map<String, MeetingReviewSuggestions> {
        val assignments = enrichment?.assignments.orEmpty().associateBy { it.proposal.proposalId }
        return items.mapNotNull { item ->
            val proposalId = item.originalProposalRef?.proposalId ?: return@mapNotNull null
            val replacements = result?.projectRelations.orEmpty().filter {
                it.source.proposalId == proposalId && it.endsTarget && it.judgment == MeetingRelationJudgment.PROPOSED
            }
            val taskChanges = result?.taskChanges.orEmpty().filter { it.proposal.proposalId == proposalId }
            val assignment = assignments[proposalId]
            if (replacements.isEmpty() && taskChanges.isEmpty() && assignment == null) {
                null
            } else {
                item.itemId to MeetingReviewSuggestions(replacements, taskChanges, assignment)
            }
        }.toMap()
    }
}
