package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceGuestProjection
import com.heymoa.workspace.domain.WorkspaceGuest
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 회의에 붙이지 않고 임시 참여자를 만든다. 설정의 임시 참여자 목록에서 미리 사람을 세워 두고, 회의에서는 고르기만 한다.
 *
 * **멤버 누구나 만든다.** 회의 화면의 「참여자 추가」가 이미 멤버 누구에게나 임시 참여자를 만들게 하므로, 회의 없이
 * 만드는 길만 ADMIN 으로 좁힐 까닭이 없다. 이름 변경·연동·삭제가 ADMIN 인 것은 이미 쌓인 기록을 바꾸기 때문이다.
 *
 * **같은 이름을 막지 않는다.** 회의에서 만들 때와 같은 규칙이다(동명이인이 정상 입력).
 * 정규화와 길이 판정은 도메인 [WorkspaceGuest.create] 가 한다.
 *
 * 이름은 사람이 쓴 글이라 로그에 남기지 않는다.
 */
@Service
class CreateWorkspaceGuestService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceGuestRepository: WorkspaceGuestRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(workspaceId: String, userId: String, displayName: String): WorkspaceGuestProjection {
        // 멤버 행을 FOR SHARE 로 잡는다. 워크스페이스 삭제가 멤버 행을 지우므로 그 뒤에 줄 서고, 삭제와 겹친 INSERT 가
        // FK 위반 500 으로 끝나지 않는다.
        workspaceAccessHandler.requireMemberForShare(workspaceId, userId)

        val saved = workspaceGuestRepository.save(WorkspaceGuest.create(workspaceId, displayName))
        val guestId = requireNotNull(saved.id) { "저장된 임시 참여자 ID가 없습니다." }

        log.info("임시 참여자 생성 완료: workspaceId={}, userId={}, guestId={}", workspaceId, userId, guestId)
        return WorkspaceGuestProjection(
            guestId = guestId,
            displayName = saved.displayName,
            // 방금 만들어 어느 회의에도 없다.
            noteCount = 0,
            createdAt = requireNotNull(saved.createdAt) { "저장된 임시 참여자에 createdAt 이 없습니다." },
        )
    }
}
