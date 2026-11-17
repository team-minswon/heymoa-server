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
    // 로그 scope_name 을 지정 쪽과 같게 둡니다. 대시보드가 로거 이름으로 읽습니다.
    private val log = LoggerFactory.getLogger(AssignSegmentSpeakerService::class.java)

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
