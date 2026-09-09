package com.heymoa.project.application

import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.domain.MeetingApprovalConflictReason
import org.slf4j.LoggerFactory
import org.springframework.dao.ConcurrencyFailureException
import org.springframework.stereotype.Service

/**
 * 회의 단위 확정입니다. 본체는 [ApproveMeetingReviewHandler] 의 RR 트랜잭션이고, 같은 프로젝트의 승인이 겹쳐
 * 잠금 조회가 직렬화 실패로 끝나면 새 스냅샷으로 한 번 다시 시도한 뒤 충돌(409)로 답합니다.
 */
@Service
class ApproveMeetingReviewService(private val approve: ApproveMeetingReviewHandler) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(command: ApproveMeetingReviewCommand): MeetingApprovalResult = try {
        approve(command)
    } catch (error: ConcurrencyFailureException) {
        log.warn(
            "회의 승인 경합 재시도: noteId={}, projectId={}, reason={}",
            command.basis.noteId,
            command.basis.projectId,
            error.javaClass.simpleName,
        )
        try {
            approve(command)
        } catch (_: ConcurrencyFailureException) {
            throw ProjectKnowledgeConflictException(listOf(MeetingApprovalConflictReason.CONCURRENT_APPROVAL))
        }
    }
}
