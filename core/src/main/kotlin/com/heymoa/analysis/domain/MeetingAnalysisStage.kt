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
    LEGACY(MeetingAnalysisSchema.LEGACY_REGIONS, null, true),
    SUMMARY_FIRST(
        listOf(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS),
        MeetingAnalysisSchema.V2,
        false,
    ),
    ITEM_ENRICHMENT(listOf(MeetingAnalysisRegion.ITEM_ENRICHMENT), MeetingAnalysisSchema.V2, true),

    /** 요청 A 의 RELATIONS 만 실패했을 때 프로젝트 대비만 다시 요청합니다. 프로젝트 대비는 요약에 기대지 않아 화자 없이 보냅니다. */
    RELATIONS_RETRY(listOf(MeetingAnalysisRegion.RELATIONS), MeetingAnalysisSchema.V2, false),
}
