package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.MeetingStartedBy

data class MeetingStartedByResponse(val userId: String, val name: String) {
    companion object {
        fun from(meetingStartedBy: MeetingStartedBy): MeetingStartedByResponse =
            MeetingStartedByResponse(meetingStartedBy.userId, meetingStartedBy.name)
    }
}
