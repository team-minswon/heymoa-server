package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingAnalysisRegion

data class MeetingAnalysisInputScope(
    val requestId: String,
    val noteId: String,
    val projectId: String,
    val previousRunId: String?,
    val requestedRegions: List<MeetingAnalysisRegion>,
    val reviewRevision: Long?,
    val references: Set<MeetingAnalysisReference>,
    val segments: Set<String>,
)
