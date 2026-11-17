package com.heymoa.diarization.presentation.api.dto

import com.heymoa.diarization.domain.LabelAssignment
import com.heymoa.diarization.domain.SpeakerTarget

internal fun speakerTargetOf(participantId: String?, userId: String?, guestId: String?): SpeakerTarget? =
    participantId?.let(SpeakerTarget::Participant)
        ?: userId?.let(SpeakerTarget::User)
        ?: guestId?.let(SpeakerTarget::Guest)

internal fun labelAssignmentOf(target: SpeakerTarget?): LabelAssignment =
    target?.let(LabelAssignment::To) ?: LabelAssignment.NotAnAttendee
