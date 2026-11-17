package com.heymoa.analysis.domain

import com.heymoa.shared.domain.MeetingAnalysisRegion

enum class MeetingAnalysisStage(
    val regions: List<MeetingAnalysisRegion>,
    val schemaVersion: Int?,
    val withSpeakers: Boolean,
) {
    /** 새 heymoa-ai 는 RELATIONS 에 담당을 싣지 않고 ITEM_ENRICHMENT 로만 내므로, 옛 요청도 담당·기한을 받으려면 그 영역을 함께 요청합니다. */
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

    ITEM_ENRICHMENT_RETRY(listOf(MeetingAnalysisRegion.ITEM_ENRICHMENT), MeetingAnalysisSchema.V2, true),

    RELATIONS_RETRY(listOf(MeetingAnalysisRegion.RELATIONS), MeetingAnalysisSchema.V2, true),
}
