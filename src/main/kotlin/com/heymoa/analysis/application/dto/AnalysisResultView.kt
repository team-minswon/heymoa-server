package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.MeetingItemKind

/**
 * 분석 잡 1건과 그 항목·근거.
 *
 * **`@QueryProjection` 생성자 프로젝션으로는 중첩 리스트를 못 만든다.** 그래서 이 타입에는
 * `@QueryProjection`이 없고 DAO가 [AnalysisJobRow] + [MeetingItemRow] 두 쿼리를 조립한다.
 *
 * [sections]는 SUCCEEDED일 때만 채워지고, 항상 [MeetingItemKind] 선언 순서
 * (`OVERVIEW → ACTION_ITEM → DECISION`)로 세 개가 다 들어간다 — 뽑을 것이 없었던 섹션은
 * `items`가 빈 배열이다. 웹이 순서를 다시 세우지 않게 하기 위해서다.
 */
data class AnalysisResultView(
    val analysisId: String,
    val noteId: String,
    val status: AnalysisJobStatus,
    val sections: List<Section>,
    val errorCode: String?,
    val errorMessage: String?,
) {
    data class Section(val kind: MeetingItemKind, val items: List<Item>)

    data class Item(val itemId: String, val content: String, val evidence: List<Evidence>)

    /** `text`·`startedAtMs`는 `transcript_segments` join 결과다. 저장된 사본이 아니다. */
    data class Evidence(val segmentId: String, val text: String, val startedAtMs: Long)
}
