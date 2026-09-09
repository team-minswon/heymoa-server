package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import io.hypersistence.tsid.TSID

enum class MeetingAnalysisRegion { RELATIONS, EVALUATION }
enum class MeetingAnalysisStatus { ACCEPTED, RUNNING, TERMINAL }
enum class MeetingRegionStatus { PENDING, SUCCEEDED, FAILED }

data class MeetingAnalysisReceipt(
    val requestId: String,
    val runId: String,
    val noteId: String,
    val projectId: String,
    val inputVersion: String,
    val previousRunId: String?,
    val status: MeetingAnalysisStatus,
    val requestedRegions: List<MeetingAnalysisRegion>,
    val regions: List<MeetingRegionReceipt>,
    val retainedResults: List<MeetingRetainedResult>,
) {
    init {
        if (listOf(requestId, runId, noteId, projectId).any { !TSID.isValid(it) } ||
            previousRunId?.let { !TSID.isValid(it) } == true || inputVersion.isBlank() ||
            requestedRegions.isEmpty() || requestedRegions.distinct().size != requestedRegions.size ||
            regions.map { it.region } != requestedRegions ||
            (status == MeetingAnalysisStatus.TERMINAL && regions.any { it.status == MeetingRegionStatus.PENDING }) ||
            retainedResults.map { it.region }.distinct().size != retainedResults.size ||
            retainedResults.any { it.region in requestedRegions }
        ) {
            throw MeetingAnalysisResultInvalidException()
        }
    }
}

data class MeetingRegionReceipt(
    val region: MeetingAnalysisRegion,
    val status: MeetingRegionStatus,
    val resultVersion: String?,
    val error: MeetingRegionError?,
) {
    init {
        val valid = when (status) {
            MeetingRegionStatus.PENDING -> resultVersion == null && error == null
            MeetingRegionStatus.SUCCEEDED -> resultVersion != null && TSID.isValid(resultVersion) && error == null
            MeetingRegionStatus.FAILED -> resultVersion == null && error != null
        }
        if (!valid) throw MeetingAnalysisResultInvalidException()
    }
}

data class MeetingRegionError(val code: String, val message: String) {
    init {
        if (code.isBlank() || message.isBlank()) throw MeetingAnalysisResultInvalidException()
    }
}

data class MeetingRetainedResult(val region: MeetingAnalysisRegion, val runId: String, val resultVersion: String) {
    init {
        if (!TSID.isValid(runId) || !TSID.isValid(resultVersion)) throw MeetingAnalysisResultInvalidException()
    }
}
