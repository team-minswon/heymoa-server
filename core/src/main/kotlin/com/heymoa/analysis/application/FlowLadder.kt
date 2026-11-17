package com.heymoa.analysis.application

import com.heymoa.shared.domain.MeetingAnalysisFlowStatus

enum class DiarizationProgress { ABSENT, RUNNING, SUCCEEDED, FAILED }

object FlowLadder {
    fun decide(
        hasLegacyResult: () -> Boolean,
        confirmed: () -> Boolean,
        latestRequestStatus: () -> MeetingAnalysisFlowStatus?,
        noteEnded: () -> Boolean,
        inputPending: () -> Boolean,
        inputOverdue: () -> Boolean,
        inAutoRequestGrace: () -> Boolean,
    ): MeetingAnalysisFlowStatus {
        if (hasLegacyResult()) return MeetingAnalysisFlowStatus.NOT_APPLICABLE
        if (confirmed()) return MeetingAnalysisFlowStatus.CONFIRMED
        latestRequestStatus()?.let { return it }
        if (!noteEnded()) return MeetingAnalysisFlowStatus.DIARIZING
        if (inputPending()) {
            return if (inputOverdue()) {
                MeetingAnalysisFlowStatus.ANALYSIS_FAILED
            } else {
                MeetingAnalysisFlowStatus.DIARIZING
            }
        }
        return if (inAutoRequestGrace()) {
            MeetingAnalysisFlowStatus.ANALYZING
        } else {
            MeetingAnalysisFlowStatus.NOT_REQUESTED
        }
    }
}
