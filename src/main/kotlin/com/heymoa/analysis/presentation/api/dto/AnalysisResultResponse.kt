package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.MeetingItemKind

data class AnalysisResultResponse(
    val analysisId: String,
    val noteId: String,
    val status: AnalysisJobStatus,
    /** SUCCEEDED면 `OVERVIEW → ACTION_ITEM → DECISION` 세 섹션, 그 밖에는 빈 배열. */
    val sections: List<SectionResponse>,
    val errorCode: String?,
    val errorMessage: String?,
    /**
     * 최신이 `FAILED` 일 때만 채워지는 **이전 성공본** (APP-421).
     *
     * 화면이 이것을 「(언제) 만든 요약입니다」와 함께 그린다. 없으면 재요청 실패가 멀쩡한
     * 요약을 통째로 가린다.
     */
    val previous: AnalysisResultResponse? = null,
) {
    data class SectionResponse(val kind: MeetingItemKind, val items: List<ItemResponse>)

    data class ItemResponse(val itemId: String, val content: String, val evidence: List<EvidenceResponse>)

    data class EvidenceResponse(val segmentId: String, val text: String, val startedAtMs: Long)

    companion object {
        fun from(view: AnalysisResultView): AnalysisResultResponse = AnalysisResultResponse(
            analysisId = view.analysisId,
            noteId = view.noteId,
            status = view.status,
            sections = view.sections.map { section ->
                SectionResponse(
                    kind = section.kind,
                    items = section.items.map { item ->
                        ItemResponse(
                            itemId = item.itemId,
                            content = item.content,
                            evidence = item.evidence.map {
                                EvidenceResponse(it.segmentId, it.text, it.startedAtMs)
                            },
                        )
                    },
                )
            },
            errorCode = view.errorCode,
            errorMessage = view.errorMessage,
            previous = view.previous?.let { from(it) },
        )
    }
}
