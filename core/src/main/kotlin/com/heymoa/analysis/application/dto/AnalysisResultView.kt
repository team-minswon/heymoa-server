package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.MeetingItemKind

/** Querydsl 생성자 프로젝션으로는 중첩 리스트를 못 만들어 투영 생성자가 없고, DAO 가 [AnalysisJobRow] + [MeetingItemRow] 두 쿼리를 조립합니다. */
data class AnalysisResultView(
    val analysisId: String,
    val noteId: String,
    val status: AnalysisJobStatus,
    val sections: List<Section>,
    val errorCode: String?,
    val errorMessage: String?,
    val retry: Retry? = null,
) {
    val analysisRunning: Boolean
        get() = (retry?.status ?: status) in RUNNING_STATUSES

    data class Retry(
        val analysisId: String,
        val status: AnalysisJobStatus,
        val errorCode: String?,
        val errorMessage: String?,
    )

    data class Section(val kind: MeetingItemKind, val items: List<Item>)

    data class Item(val itemId: String, val content: String, val evidence: List<Evidence>)

    data class Evidence(val segmentId: String, val text: String, val startedAtMs: Long)

    companion object {
        private val RUNNING_STATUSES = setOf(AnalysisJobStatus.PENDING, AnalysisJobStatus.RUNNING)
    }
}
