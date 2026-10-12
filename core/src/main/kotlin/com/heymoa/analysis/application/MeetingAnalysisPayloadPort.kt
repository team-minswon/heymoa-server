package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.analysis.application.dto.PriorNote
import com.heymoa.analysis.domain.MeetingAnalysisStage

interface MeetingAnalysisPayloadPort {
    fun create(
        requestId: String,
        source: MeetingAnalysisSource,
        requestedBy: String,
        stage: MeetingAnalysisStage = MeetingAnalysisStage.LEGACY,
        priorNotes: List<PriorNote> = emptyList(),
    ): String
}
