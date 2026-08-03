package com.heymoa.acceptance

import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.NotificationSteps
import com.heymoa.support.acceptance.WorkspaceSteps
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasItem
import org.junit.jupiter.api.Test

/**
 * 초대를 보내고 → 피초대자가 알림으로 받고 → 수락해 멤버가 되기까지.
 *
 * API 여섯 개(초대 생성 · 알림 조회 · 읽음 처리 · 수락 · 멤버 조회 · 초대 목록)를 잇는다.
 * 하나씩 떼어 보면 각자 통과하지만, **초대 하나가 알림·멤버십·초대 목록 셋을 동시에 움직인다는
 * 것**은 이렇게 이어서만 확인된다.
 */
class WorkspaceInvitationAcceptanceTest(private val 워크스페이스: WorkspaceSteps, private val 알림: NotificationSteps) :
    AbstractAcceptanceTest() {
    @Test
    fun `초대를 수락하면 멤버가 되고 대기 중 초대에서 사라진다`() {
        val 관리자 = 워크스페이스.사용자를_만든다("관리자", "admin@example.com")
        val 피초대자 = 워크스페이스.사용자를_만든다("피초대자", "invitee@example.com")
        val 제품팀 = 워크스페이스.워크스페이스를_만든다("제품팀")
        워크스페이스.참여시킨다(제품팀, 관리자, WorkspaceMemberRole.ADMIN)

        val 초대ID = 워크스페이스.초대한다(관리자, 제품팀, "invitee@example.com", WorkspaceMemberRole.MEMBER)

        val 알림ID = 알림.알림을_조회한다(피초대자)
            .statusCode(200)
            .body("data.unreadCount", equalTo(1))
            .body("data.notifications[0].invitation.invitationId", equalTo(초대ID))
            .body("data.notifications[0].invitation.status", equalTo("PENDING"))
            .body("data.notifications[0].invitation.workspaceName", equalTo("제품팀"))
            .body("data.notifications[0].invitation.inviterName", equalTo("관리자"))
            .extract()
            .path<String>("data.notifications[0].notificationId")

        알림.읽음으로_표시한다(피초대자, 알림ID)
            .statusCode(200)
            .body("data.notificationId", equalTo(알림ID))

        워크스페이스.초대를_수락한다(피초대자, 초대ID)
            .statusCode(200)
            .body("data.status", equalTo("ACCEPTED"))

        워크스페이스.멤버를_조회한다(관리자, 제품팀)
            .statusCode(200)
            .body("data.members.size()", equalTo(2))
            .body("data.members.userId", hasItem(피초대자.id))

        워크스페이스.초대_목록을_조회한다(관리자, 제품팀)
            .statusCode(200)
            .body("data.invitations.size()", equalTo(0))
    }
}
