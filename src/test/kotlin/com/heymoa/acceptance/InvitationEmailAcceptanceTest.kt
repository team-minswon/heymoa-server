package com.heymoa.acceptance

import com.heymoa.outbox.application.PublishOutboxHandler
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.WorkspaceSteps
import com.heymoa.workspace.application.InvitationEmail
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasItem
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Qualifier

/**
 * 미가입자를 이메일로 초대하고 → 그 사람이 가입한 뒤 → 메일 링크의 토큰으로 합류하기까지 (APP-148).
 *
 * 가입자 초대 흐름은 [WorkspaceInvitationAcceptanceTest]가 본다. 이쪽은 **토큰이 이메일로만
 * 전달된다는 것**이 핵심이다 — 원본 토큰은 DB에 없고 발송 페이로드가 유일한 통로라
 * [RecordingInvitationEmailSender]로 가로채야 시나리오가 성립한다.
 */
class InvitationEmailAcceptanceTest(
    private val 워크스페이스: WorkspaceSteps,
    private val recordingSender: RecordingInvitationEmailSender,
    private val publishOutboxHandler: PublishOutboxHandler,
) : AbstractAcceptanceTest() {
    @Test
    fun `미가입자 초대 이메일 링크로 가입 후 합류한다`() {
        val 관리자 = 워크스페이스.사용자를_만든다("관리자", "admin@example.com")
        val 제품팀 = 워크스페이스.워크스페이스를_만든다("제품팀")
        워크스페이스.참여시킨다(제품팀, 관리자, WorkspaceMemberRole.ADMIN)
        // 앞선 테스트가 큐에 남긴 발송이 reset 뒤에 도착해 엉뚱한 토큰을 집어가지 않게 먼저 비운다
        발송이_끝나기를_기다린다()
        recordingSender.reset()

        // 가입하지 않은 이메일이어도 초대는 만들어진다 — 그것이 이 기능의 전부다
        워크스페이스.초대한다(관리자, 제품팀, "stranger@example.com", WorkspaceMemberRole.MEMBER)

        val 토큰 = 발송된_이메일().acceptUrl.substringAfter("token=")

        // 구글 OAuth 자동 가입을 사용자 저장으로 대체한다
        val 낯선이 = 워크스페이스.사용자를_만든다("낯선이", "stranger@example.com")

        워크스페이스.토큰으로_초대를_수락한다(낯선이, 토큰)
            .statusCode(200)
            .body("data.status", equalTo("ACCEPTED"))
            .body("data.workspaceId", equalTo(제품팀.id))

        워크스페이스.멤버를_조회한다(관리자, 제품팀)
            .statusCode(200)
            .body("data.members.userId", hasItem(낯선이.id))

        // 같은 링크를 다시 눌러도 두 번 합류하지 않는다
        워크스페이스.토큰으로_초대를_수락한다(낯선이, 토큰)
            .statusCode(409)
            .body("error.code", equalTo("INVITATION_NOT_PENDING"))
    }

    /**
     * 발송은 아웃박스 poller 가 한다. 주기를 기다리지 않고 **여기서 직접 비운다** --
     * 검사가 시계에 안 매달린다.
     */
    private fun 발송이_끝나기를_기다린다() {
        repeat(100) { if (!publishOutboxHandler.publishNext()) return }
        throw AssertionError("아웃박스가 100건 안에 안 비었습니다")
    }

    private fun 발송된_이메일(): InvitationEmail {
        발송이_끝나기를_기다린다()
        return requireNotNull(recordingSender.lastEmail) { "발송 핸들러가 호출되지 않았습니다" }
    }
}
