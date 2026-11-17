package com.heymoa.analysis.domain

import com.heymoa.shared.domain.MeetingAnalysisRegion

object MeetingAnalysisSchema {
    const val V2 = 2

    val LEGACY_REGIONS =
        listOf(MeetingAnalysisRegion.RELATIONS, MeetingAnalysisRegion.EVALUATION, MeetingAnalysisRegion.SUMMARY)
}
