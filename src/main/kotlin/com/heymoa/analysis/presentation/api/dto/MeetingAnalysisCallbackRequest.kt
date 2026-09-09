package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.fasterxml.jackson.databind.JsonNode
import com.heymoa.analysis.domain.MeetingAnalysisReceipt
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionError
import com.heymoa.analysis.domain.MeetingRegionReceipt
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingRetainedResult

data class MeetingAnalysisCallbackRequest(
    val requestId: String,
    val runId: String,
    val noteId: String,
    val projectId: String,
    val inputVersion: String,
    @param:JsonProperty(required = true) val previousRunId: String?,
    val status: MeetingAnalysisStatus,
    val requestedRegions: List<MeetingAnalysisRegion>,
    val regions: List<Region>,
    val retainedResults: List<MeetingRetainedResult>,
) {
    fun toReceipt() = MeetingAnalysisReceipt(
        requestId, runId, noteId, projectId, inputVersion, previousRunId, status,
        requestedRegions, regions.map { MeetingRegionReceipt(it.region, it.status, it.resultVersion, it.error) },
        retainedResults,
    )

    data class Region(
        val region: MeetingAnalysisRegion,
        val status: MeetingRegionStatus,
        val resultVersion: String? = null,
        val error: MeetingRegionError? = null,
        @param:JsonSetter(nulls = Nulls.FAIL) val result: JsonNode? = null,
    )
}
