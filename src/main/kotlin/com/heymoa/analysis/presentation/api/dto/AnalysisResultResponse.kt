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
        )
    }
}
