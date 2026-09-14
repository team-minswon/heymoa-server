package com.heymoa.analysis.application.dto

/** 같은 실행의 RELATIONS 결과 안에서 관계 하나를 가리키는 (출발, 도착, 종류). 관계에는 식별자가 없다. */
data class MeetingRelationKey(
    val source: MeetingAnalysisReference,
    val target: MeetingAnalysisReference,
    val kind: String,
) {
    val references: List<MeetingAnalysisReference>
        get() = listOf(source, target)
}
