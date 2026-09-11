package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingReviewSuggestions
import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.analysis.domain.MeetingReviewItem
import org.springframework.stereotype.Component

/**
 * 검토 조회에 싣는 분석 제안. 표로 풀지 않고 최신 분석 요청의 성공 콜백 원문을 읽어 검토 항목의 원장 명제에 붙입니다.
 * 사람이 추가한 항목은 원장 명제가 없어 제안이 없습니다.
 */
@Component
class MeetingReviewSuggestionHandler(
    private val requests: MeetingAnalysisRequestRepository,
    private val results: MeetingRelationsResultReader,
) {
    /** 제안이 있는 검토 항목만 담습니다. 대체는 끝내자는(endsTarget) 제안 관계, 할 일 변경은 그 명제에서 온 변경 제안입니다. */
    fun suggestions(noteId: String, items: List<MeetingReviewItem>): Map<String, MeetingReviewSuggestions> {
        val result = requests.findLatestByNoteId(noteId)?.callbackBody?.let(results::relations) ?: return emptyMap()
        return items.mapNotNull { item ->
            val original = item.originalProposalRef ?: return@mapNotNull null
            val reference = MeetingAnalysisReference(original.proposalId, original.revision)
            val replacements = result.projectRelations.filter {
                it.source == reference && it.endsTarget && it.judgment == MeetingRelationJudgment.PROPOSED
            }
            val taskChanges = result.taskChanges.filter { it.proposal == reference }
            if (replacements.isEmpty() && taskChanges.isEmpty()) {
                null
            } else {
                item.itemId to MeetingReviewSuggestions(replacements, taskChanges)
            }
        }.toMap()
    }
}
