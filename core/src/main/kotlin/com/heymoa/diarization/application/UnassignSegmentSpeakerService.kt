package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.SegmentSpeaker
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UnassignSegmentSpeakerService(
    private val lockDiarizedSegment: LockDiarizedSegmentHandler,
    private val assignmentRepository: SegmentSpeakerAssignmentRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, noteId: String, segmentId: String): SegmentSpeaker {
        lockDiarizedSegment.lock(userId, noteId, segmentId)
        val existing = assignmentRepository.findBySegmentId(segmentId)
        existing?.let(assignmentRepository::delete)
        log.info(
            "발화 화자 지정 해제 완료: noteId={}, segmentId={}, had={}, userId={}",
            noteId,
            segmentId,
            existing != null,
            userId,
        )
        return SegmentSpeaker(segmentId, null)
    }
}
