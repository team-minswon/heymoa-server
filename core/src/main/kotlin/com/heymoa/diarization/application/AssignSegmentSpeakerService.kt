package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.SegmentSpeaker
import com.heymoa.diarization.domain.SegmentSpeakerAssignment
import com.heymoa.diarization.domain.SpeakerTarget
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AssignSegmentSpeakerService(
    private val lockDiarizedSegment: LockDiarizedSegmentHandler,
    private val speakerTargets: SpeakerTargetHandler,
    private val assignmentRepository: SegmentSpeakerAssignmentRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, noteId: String, segmentId: String, target: SpeakerTarget): SegmentSpeaker {
        lockDiarizedSegment.lock(userId, noteId, segmentId)
        val existing = assignmentRepository.findBySegmentId(segmentId)
        val participantId = speakerTargets.participantIdOf(userId, noteId, target)
        if (existing != null) {
            existing.assignTo(participantId, userId)
            assignmentRepository.save(existing)
        } else {
            assignmentRepository.save(SegmentSpeakerAssignment.create(noteId, segmentId, participantId, userId))
        }

        log.info(
            "발화 화자 연결 완료: noteId={}, segmentId={}, participantId={}, userId={}",
            noteId,
            segmentId,
            participantId,
            userId,
        )
        return SegmentSpeaker(segmentId, participantId)
    }
}
