package com.heymoa.diarization.presentation.api.dto

import com.heymoa.diarization.application.dto.SegmentSpeaker

data class SegmentSpeakerResponse(val segmentId: String, val assignedParticipantId: String?) {
    companion object {
        fun from(speaker: SegmentSpeaker) = SegmentSpeakerResponse(speaker.segmentId, speaker.assignedParticipantId)
    }
}
