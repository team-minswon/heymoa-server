package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.dto.PatchMeetingReviewItemCommand
import com.heymoa.shared.application.Patched
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 에이전트가 한 노트의 검토 항목 여럿을 한 번에 고칩니다. 검토는 판 하나·잠금 하나로 묶여 있어 일부만 반영하면 의미가
 * 깨지므로, 검토를 한 번 잠그고 항목마다 최신 값 위에 바꾼 필드만 얹습니다. 한 항목이라도 거절되면 트랜잭션이 되돌려
 * 아무 항목도 바뀌지 않습니다. 검사는 단건 수정과 같은 [PatchMeetingReviewItemHandler] 를 지납니다.
 *
 * 잠근 검토 인스턴스 하나를 항목마다 이어 바꾸고 저장합니다. 저장이 돌려준 사본은 응답에만 쓰고 다시 바꾸지 않습니다.
 */
@Service
class BatchPatchMeetingReviewItemsService(
    private val access: MeetingReviewAccessHandler,
    private val items: PatchMeetingReviewItemHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 항목 순서대로의 결과입니다. 마지막 결과의 검토가 모두 반영된 뒤의 검토입니다. */
    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        commands: List<PatchMeetingReviewItemCommand>,
    ): List<Patched<MeetingReviewSnapshot>> {
        val review = access.lockReview(userId, noteId)
        val patched = commands.map { items.patch(review, it) }
        log.info("검토 항목 일괄 수정 완료: userId={}, noteId={}, count={}", userId, noteId, commands.size)
        return patched
    }
}
