package com.heymoa.analysis.domain

import com.heymoa.shared.domain.MeetingAnalysisRegion

/**
 * 보관하는 요청의 모양입니다. 옛 모양은 화자 분리를 기다린 요청 하나이고, 판 2 는 회의 종료 직후의 요청 A 와 화자 분리 뒤의
 * 요청 B 입니다. 단계는 요청한 영역 목록으로 드러나므로 본문에 따로 싣지 않습니다.
 */
enum class MeetingAnalysisStage(
    val regions: List<MeetingAnalysisRegion>,
    val schemaVersion: Int?,
    val withSpeakers: Boolean,
) {
    /**
     * 새 heymoa-ai 는 RELATIONS 에 담당을 싣지 않고 ITEM_ENRICHMENT 로만 냅니다(APP-922). 그래서 두 단계 요청이 꺼진 옛 요청도
     * 담당·기한을 받으려면 그 영역을 함께 요청합니다. 이미 보관된 옛 요청의 영역은 [MeetingAnalysisSchema.LEGACY_REGIONS] 그대로입니다.
     */
    LEGACY(MeetingAnalysisSchema.LEGACY_REGIONS + MeetingAnalysisRegion.ITEM_ENRICHMENT, null, true),
    SUMMARY_FIRST(
        listOf(MeetingAnalysisRegion.SUMMARY),
        MeetingAnalysisSchema.V2,
        false,
    ),
    ITEM_ENRICHMENT(
        listOf(MeetingAnalysisRegion.RELATIONS, MeetingAnalysisRegion.ITEM_ENRICHMENT),
        MeetingAnalysisSchema.V2,
        true,
    ),

    /** 관계가 이미 성공했으면 그 결과와 검토 선택을 유지하고 담당만 다시 요청합니다. */
    ITEM_ENRICHMENT_RETRY(listOf(MeetingAnalysisRegion.ITEM_ENRICHMENT), MeetingAnalysisSchema.V2, true),

    /** 요청 A 의 RELATIONS 만 실패했을 때 관계를 다시 요청합니다. 요청 B 와 같은 화자 문맥을 사용합니다. */
    RELATIONS_RETRY(listOf(MeetingAnalysisRegion.RELATIONS), MeetingAnalysisSchema.V2, true),
}
