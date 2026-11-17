package com.heymoa.diarization.application.dto

import com.heymoa.diarization.domain.LabelAssignment

data class SpeakerAssignmentCommand(val label: String, val assignment: LabelAssignment)
