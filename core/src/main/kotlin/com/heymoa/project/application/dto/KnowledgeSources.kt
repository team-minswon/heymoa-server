package com.heymoa.project.application.dto

import com.heymoa.project.domain.ProjectTaskChangeSource

data class KnowledgeSources(
    val itemMeetings: Map<String, List<String>>,
    val relationMeetings: Map<String, String>,
    val meetingTitles: Map<String, String>,
    val taskRevisedBy: Map<String, ProjectTaskChangeSource>,
)
