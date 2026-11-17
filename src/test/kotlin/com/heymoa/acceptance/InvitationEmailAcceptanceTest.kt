package com.heymoa.acceptance

import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.WorkspaceSteps
import com.heymoa.support.outbox.OutboxDrain
import com.heymoa.workspace.application.InvitationEmail
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasItem
import org.junit.jupiter.api.Test

class InvitationEmailAcceptanceTest(
    private val 워크스페이스: WorkspaceSteps,
    private val recordingSender: RecordingInvitationEmailSender,
    private val 아웃박스를_비운다: OutboxDrain,
) : AbstractAcceptanceTest() {
    @Test
    fun `미가입자 초대 이메일 링크로 가입 후 합류한다`() {
        val 관리자 = 워크스페이스.사용자를_만든다("관리자", "admin@example.com")
        val 제품팀 = 워크스페이스.워크스페이스를_만든다("제품팀")
        워크스페이스.참여시킨다(제품팀, 관리자, WorkspaceMemberRole.ADMIN)
        아웃박스를_비운다()
        recordingSender.reset()

        워크스페이스.초대한다(관리자, 제품팀, "stranger@example.com", WorkspaceMemberRole.MEMBER)

        val 토큰 = 발송된_이메일().acceptUrl.substringAfter("token=")

        val 낯선이 = 워크스페이스.사용자를_만든다("낯선이", "stranger@example.com")

        워크스페이스.토큰으로_초대를_수락한다(낯선이, 토큰)
            .statusCode(200)
            .body("data.status", equalTo("ACCEPTED"))
            .body("data.workspaceId", equalTo(제품팀.id))

        워크스페이스.멤버를_조회한다(관리자, 제품팀)
            .statusCode(200)
            .body("data.members.userId", hasItem(낯선이.id))

        워크스페이스.토큰으로_초대를_수락한다(낯선이, 토큰)
            .statusCode(409)
            .body("error.code", equalTo("INVITATION_NOT_PENDING"))
    }

    private fun 발송된_이메일(): InvitationEmail {
        아웃박스를_비운다()
        return requireNotNull(recordingSender.lastEmail) { "발송 핸들러가 호출되지 않았습니다" }
    }
}
