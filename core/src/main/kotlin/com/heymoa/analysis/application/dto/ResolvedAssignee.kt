package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.AssigneeType

sealed interface ResolvedAssignee {
    data class Person(val type: AssigneeType, val id: String, val name: String, val image: String?) : ResolvedAssignee

    data class SpeakerLabel(val noteId: String, val label: String) : ResolvedAssignee
}
