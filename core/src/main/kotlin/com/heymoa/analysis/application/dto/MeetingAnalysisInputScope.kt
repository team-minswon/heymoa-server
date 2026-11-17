package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.Assignee
import com.heymoa.shared.domain.MeetingAnalysisRegion

data class MeetingAnalysisInputScope(
    val requestId: String,
    val schemaVersion: Int?,
    val noteId: String,
    val projectId: String,
    val requestedRegions: List<MeetingAnalysisRegion>,
    val references: Set<MeetingAnalysisReference>,
    val segments: Set<String>,
    val speakers: Set<String>,
    val participants: Set<Assignee>,
    val actionItems: Set<MeetingAnalysisReference>,
) {
    fun covers(assignee: MeetingAssigneeReference) = when (assignee) {
        is MeetingAssigneeReference.Speaker -> assignee.speakerId in speakers
        is MeetingAssigneeReference.Participant -> assignee.person in participants
    }
}
