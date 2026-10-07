package com.heymoa.diarization.application

import com.heymoa.workspace.application.GuestLinkSpeakerPort
import org.springframework.stereotype.Component

/** 임시 참여자 연동의 화자 지정 쪽 구현 (APP-967). */
@Component
class GuestLinkSpeakerAdapter(
    private val speakerAssignmentRepository: SpeakerAssignmentRepository,
    private val segmentSpeakerAssignmentRepository: SegmentSpeakerAssignmentRepository,
) : GuestLinkSpeakerPort {
    override fun repointSpeakers(fromParticipantId: String, toParticipantId: String): Long =
        speakerAssignmentRepository.repointParticipant(fromParticipantId, toParticipantId) +
            segmentSpeakerAssignmentRepository.repointParticipant(fromParticipantId, toParticipantId)
}
