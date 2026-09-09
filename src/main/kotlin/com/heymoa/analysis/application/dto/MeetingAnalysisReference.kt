package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingReferenceType

data class MeetingAnalysisReference(val type: MeetingReferenceType, val id: String, val revision: Long)
