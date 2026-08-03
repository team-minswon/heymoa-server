package com.heymoa.acceptance

import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.IntegrationSteps
import com.heymoa.support.acceptance.WorkspaceSteps
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test

/**
 * 도구 연동을 켜고 → provider가 콜백으로 돌려보내고 → 목록에 뜨고 → 해제하기까지.
 *
 * 이 흐름의 급소는 **authorize가 발급한 짝이 콜백에서 다시 만나는가**다. `state`는 리다이렉트
 * URL로, `nonce`는 `Set-Cookie`로 서로 다른 경로를 타고 나갔다가 콜백 요청 하나로 함께 돌아온다.
 * 쿠키 이름·`Path`·`SameSite` 중 하나만 어긋나도 브라우저가 쿠키를 안 실어 **모든 연동이
 * 실패**하는데, 서비스 테스트는 nonce를 인자로 건네받으므로 그 어긋남을 원리적으로 못 봅니다.
 *
 * 짝이 안 맞을 때 열리는 것이 아니라 **닫히는지**(fail-closed)까지 같이 봅니다 — 그쪽이 뚫리면
 * 남의 계정에 내 도구가 붙습니다.
 */
class ToolIntegrationAcceptanceTest(private val 워크스페이스: WorkspaceSteps, private val 연동: IntegrationSteps) :
    AbstractAcceptanceTest() {
    @Test
    fun `연동을 시작해 콜백까지 마치면 목록에 뜨고 해제하면 사라진다`() {
        val 관리자 = 워크스페이스.사용자를_만든다("관리자", "integration-admin@example.com")
        val 제품팀 = 워크스페이스.워크스페이스를_만든다("제품팀")
        워크스페이스.참여시킨다(제품팀, 관리자, WorkspaceMemberRole.ADMIN)

        val 시작 = 연동.연동을_시작한다(관리자, 제품팀, "LINEAR")
        assertThat(시작.authorizeUrl).startsWith("https://linear.test/oauth/authorize")
        assertThat(시작.nonce).isNotBlank()

        연동.provider가_토큰을_내준다()
        연동.provider가_콜백으로_돌려보낸다("LINEAR", 시작.state, 시작.nonce)
            .statusCode(302)
            .header("Location", equalTo("http://localhost:3000/settings/integrations?provider=LINEAR&status=connected"))

        연동.연동_목록을_조회한다(관리자, 제품팀)
            .statusCode(200)
            .body("data.integrations.find { it.provider == 'LINEAR' }.connected", equalTo(true))
            .body("data.integrations.find { it.provider == 'LINEAR' }.connectedBy", equalTo("관리자"))

        연동.연동을_해제한다(관리자, 제품팀, "LINEAR").statusCode(204)

        연동.연동_목록을_조회한다(관리자, 제품팀)
            .statusCode(200)
            .body("data.integrations.find { it.provider == 'LINEAR' }.connected", equalTo(false))
    }

    @Test
    fun `nonce 쿠키 없는 콜백은 연동을 만들지 않는다`() {
        val 관리자 = 워크스페이스.사용자를_만든다("관리자", "integration-csrf@example.com")
        val 제품팀 = 워크스페이스.워크스페이스를_만든다("제품팀")
        워크스페이스.참여시킨다(제품팀, 관리자, WorkspaceMemberRole.ADMIN)
        val 시작 = 연동.연동을_시작한다(관리자, 제품팀, "LINEAR")

        // 남이 가로챈 state만 들고 콜백을 때리는 경우다. 쿠키는 그 사람 브라우저에 없다.
        연동.provider가_콜백으로_돌려보낸다("LINEAR", 시작.state, nonce = null)
            .statusCode(302)
            .header("Location", equalTo("http://localhost:3000/settings/integrations?provider=LINEAR&status=error"))

        연동.연동_목록을_조회한다(관리자, 제품팀)
            .statusCode(200)
            .body("data.integrations.find { it.provider == 'LINEAR' }.connected", equalTo(false))
    }
}
