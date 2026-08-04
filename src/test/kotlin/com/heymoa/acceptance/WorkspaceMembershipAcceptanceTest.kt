package com.heymoa.acceptance

import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.WorkspaceSteps
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test

/**
 * 소유권 이전 흐름 — 전용 API가 없어 "상대를 ADMIN으로 올린다 + 내가 나간다" 두 호출로 이룬다.
 *
 * 역할 변경 · 추방 · 나가기 API 각각의 계약·에러는 `WorkspaceMemberControllerDocsTest`가, 업무
 * 규칙은 `WorkspaceMemberChangeIT`가 이미 본다. 여기서는 그 API들을 이어 붙였을 때 **멤버
 * 목록·재초대 가능 여부**가 기대대로 움직이는지를 본다.
 */
class WorkspaceMembershipAcceptanceTest(private val 워크스페이스: WorkspaceSteps) : AbstractAcceptanceTest() {
    @Test
    fun `관리자를 넘기고 원래 관리자가 나가면 목록에서 사라진다`() {
        val 제품팀 = 워크스페이스.워크스페이스를_만든다("제품팀")
        val 관리자 = 워크스페이스.사용자를_만든다("관리자", "admin@example.com")
        워크스페이스.참여시킨다(제품팀, 관리자, WorkspaceMemberRole.ADMIN)
        val 후임 = 워크스페이스.사용자를_만든다("후임", "successor@example.com")

        val 초대ID = 워크스페이스.초대한다(관리자, 제품팀, "successor@example.com", WorkspaceMemberRole.MEMBER)
        워크스페이스.초대를_수락한다(후임, 초대ID)

        워크스페이스.역할을_바꾼다(관리자, 제품팀, 후임, WorkspaceMemberRole.ADMIN)
        워크스페이스.나간다(관리자, 제품팀)

        워크스페이스.멤버를_조회한다(후임, 제품팀)
            .statusCode(200)
            .body("data.members.userId", not(hasItem(관리자.id)))
            .body("data.members.userId", hasItem(후임.id))
    }

    @Test
    fun `추방당하면 그 워크스페이스를 더 이상 조회할 수 없다`() {
        val 제품팀 = 워크스페이스.워크스페이스를_만든다("제품팀")
        val 관리자 = 워크스페이스.사용자를_만든다("관리자", "admin2@example.com")
        워크스페이스.참여시킨다(제품팀, 관리자, WorkspaceMemberRole.ADMIN)
        val 멤버 = 워크스페이스.사용자를_만든다("멤버", "member2@example.com")

        val 초대ID = 워크스페이스.초대한다(관리자, 제품팀, "member2@example.com", WorkspaceMemberRole.MEMBER)
        워크스페이스.초대를_수락한다(멤버, 초대ID)

        워크스페이스.추방한다(관리자, 제품팀, 멤버)

        // 비멤버에게는 존재를 숨긴다
        워크스페이스.멤버를_조회한다(멤버, 제품팀).statusCode(404)
    }

    @Test
    fun `추방한 사람을 다시 초대할 수 있다`() {
        val 제품팀 = 워크스페이스.워크스페이스를_만든다("제품팀")
        val 관리자 = 워크스페이스.사용자를_만든다("관리자", "admin3@example.com")
        워크스페이스.참여시킨다(제품팀, 관리자, WorkspaceMemberRole.ADMIN)
        val 멤버 = 워크스페이스.사용자를_만든다("멤버", "member3@example.com")

        val 첫_초대ID = 워크스페이스.초대한다(관리자, 제품팀, "member3@example.com", WorkspaceMemberRole.MEMBER)
        워크스페이스.초대를_수락한다(멤버, 첫_초대ID)
        워크스페이스.추방한다(관리자, 제품팀, 멤버)

        // 대기 중 초대도 멤버십도 없으므로 중복 판정에 걸리지 않는다 (설계 §7.4)
        val 두번째_초대ID = 워크스페이스.초대한다(관리자, 제품팀, "member3@example.com", WorkspaceMemberRole.MEMBER)
        워크스페이스.초대를_수락한다(멤버, 두번째_초대ID)

        워크스페이스.멤버를_조회한다(관리자, 제품팀)
            .statusCode(200)
            .body("data.members.userId", hasItem(멤버.id))
    }
}
