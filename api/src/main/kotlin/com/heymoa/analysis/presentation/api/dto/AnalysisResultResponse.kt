package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.MeetingItemKind

data class AnalysisResultResponse(
    val analysisId: String,
    /** 지금 분석이 도는지. 성공본이 있으면 `retry` 쪽, 첫 분석이면 이 응답의 `status` 를 서버가 한 값으로 답합니다. */
    val analysisRunning: Boolean,
    val noteId: String,
    val status: AnalysisJobStatus,
    /** SUCCEEDED 면 `OVERVIEW → ACTION_ITEM → DECISION` 세 섹션, 그 밖에는 빈 배열입니다. */
    val sections: List<SectionResponse>,
    val errorCode: String?,
    val errorMessage: String?,
    /** 이 요약보다 나중에 시도된 재요약의 상태입니다. 없으면 null 이고 내용은 싣지 않습니다. */
    val retry: RetryResponse? = null,
) {
    data class RetryResponse(
        val analysisId: String,
        val status: AnalysisJobStatus,
        val errorCode: String?,
        val errorMessage: String?,
    )

    data class SectionResponse(val kind: MeetingItemKind, val items: List<ItemResponse>)

    data class ItemResponse(val itemId: String, val content: String, val evidence: List<EvidenceResponse>)

    data class EvidenceResponse(val segmentId: String, val text: String, val startedAtMs: Long)

    companion object {
        fun from(view: AnalysisResultView): AnalysisResultResponse = AnalysisResultResponse(
            analysisId = view.analysisId,
            analysisRunning = view.analysisRunning,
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
            retry = view.retry?.let {
                RetryResponse(
                    analysisId = it.analysisId,
                    status = it.status,
                    errorCode = it.errorCode,
                    errorMessage = it.errorMessage,
                )
            },
        )
    }
}
