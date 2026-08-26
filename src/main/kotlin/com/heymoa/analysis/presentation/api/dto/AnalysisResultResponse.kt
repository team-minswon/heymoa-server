package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonInclude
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
     * 이 요약보다 나중에 시도된 재요약의 상태 (APP-421). 없으면 `null`.
     *
     * 요약 본문은 언제나 마지막 성공본 하나다. 이 값은 그 위에 「다시 만드는 중」·「다시
     * 만들지 못했습니다」 한 줄을 만들 뿐 **내용을 싣지 않는다.**
     */
    val retry: RetryResponse? = null,
) {
    data class RetryResponse(
        val analysisId: String,
        val status: AnalysisJobStatus,
        val errorCode: String?,
        val errorMessage: String?,
    )

    data class SectionResponse(val kind: MeetingItemKind, val items: List<ItemResponse>)

    data class ItemResponse(
        val itemId: String,
        val content: String,
        val evidence: List<EvidenceResponse>,
        @field:JsonInclude(JsonInclude.Include.NON_EMPTY)
        val sourceCandidates: List<SourceCandidateResponse>,
    )

    data class SourceCandidateResponse(val candidateId: String, val revision: Long)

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
                            sourceCandidates = item.sourceCandidates.map {
                                SourceCandidateResponse(it.candidateId, it.revision)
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
