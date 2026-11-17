package com.heymoa.diarization.domain

sealed interface SpeakerTarget {
    data class Participant(val participantId: String) : SpeakerTarget

    data class User(val userId: String) : SpeakerTarget

    data class Guest(val guestId: String) : SpeakerTarget
}

sealed interface LabelAssignment {
    data class To(val target: SpeakerTarget) : LabelAssignment

    data object NotAnAttendee : LabelAssignment
}
