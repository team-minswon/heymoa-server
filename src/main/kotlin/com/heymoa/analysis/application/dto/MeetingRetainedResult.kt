package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingAnalysisRegion

data class MeetingRetainedResult(val region: MeetingAnalysisRegion, val runId: String, val resultVersion: String)
