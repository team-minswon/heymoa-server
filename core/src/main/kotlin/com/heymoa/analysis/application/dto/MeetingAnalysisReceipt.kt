package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion

data class MeetingAnalysisReceipt(
    val schemaVersion: Int?,
    val status: MeetingAnalysisStatus,
    val requestId: String?,
    val runId: String,
    val noteId: String?,
    val projectId: String?,
    val inputVersion: String,
    val requestedRegions: List<MeetingAnalysisRegion>?,
    val regions: List<MeetingRegionReceipt>,
) {
    val relationsSucceeded: Boolean
        get() = regions.any {
            it.region == MeetingAnalysisRegion.RELATIONS && it.status == MeetingRegionStatus.SUCCEEDED
        }
}
