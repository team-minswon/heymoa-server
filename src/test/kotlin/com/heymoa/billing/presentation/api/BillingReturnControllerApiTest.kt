package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.SetupRepository
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.SwitchableBillingSecrets
import io.restassured.RestAssured.given
import io.restassured.config.RedirectConfig.redirectConfig
import io.restassured.config.RestAssuredConfig
import io.restassured.response.ExtractableResponse
import io.restassured.response.Response
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Value

/**
 * 공개 callback 하나를 실제 DB 로 본다. 리다이렉트를 따라가지 않고 응답 그 자체(303·헤더·Location)를 본다.
 * 응답이 성공·거절과 무관하게 같아야 state 를 맞혀 보는 쪽이 결과를 알 수 없다.
 */
class BillingReturnControllerApiTest(
    private val scenario: BillingScenario,
    private val setups: SetupRepository,
    private val pg: ScriptedBillingProvider,
    private val secrets: SwitchableBillingSecrets,
    @Value("\${app.web.base-url}") private val webBaseUrl: String,
) : AbstractApiTest() {
    private val noRedirect = RestAssuredConfig.config().redirect(redirectConfig().followRedirects(false))

    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun configureSecrets() {
        secrets.unconfigured = false
    }

    @Test
    fun `결제 비밀값이 구성되지 않은 서버의 callback 은 500 이 아니라 같은 303 으로 끝난다`() {
        val created = scenario.create(scenario.team())
        // 운영 기본값처럼 billing.secret.* 가 비었다
        secrets.unconfigured = true

        val response = success(created.setupId, "x".repeat(10), "bk_fake_1", scenario.customerKeyOf(created))

        assertRedirect(response, created.setupId)
        secrets.unconfigured = false
        assertThat(status(created.setupId)).isEqualTo(SetupStatus.CREATED)
    }

    @Test
    fun `성공 callback 은 인증을 받고 민감값 없는 등록 화면으로 303 을 보낸다`() {
        val created = scenario.create(scenario.team())
        val billingKey = "bk_fake_1"

        val response = success(created.setupId, scenario.stateOf(created), billingKey, scenario.customerKeyOf(created))

        assertRedirect(response, created.setupId)
        assertThat(response.header("Location")).doesNotContain(billingKey, scenario.stateOf(created), "customerKey")
        assertThat(status(created.setupId)).isEqualTo(SetupStatus.AUTHORIZED)
    }

    @Test
    fun `페이플처럼 POST 폼으로 돌아온 결과도 같은 인증으로 받는다`() {
        val created = scenario.create(scenario.team())

        val response = given().config(noRedirect)
            .queryParam("setupId", created.setupId)
            .queryParam("state", scenario.stateOf(created))
            .contentType("application/x-www-form-urlencoded")
            .formParam("billingKey", "bk_fake_post")
            .formParam("customerKey", scenario.customerKeyOf(created))
            .post("/v1/billing/returns/success")
            .then().extract()

        assertRedirect(response, created.setupId)
        assertThat(response.header("Location")).doesNotContain("bk_fake_post")
        assertThat(status(created.setupId)).isEqualTo(SetupStatus.AUTHORIZED)
    }

    @Test
    fun `위조한 state 는 등록을 바꾸지 않고 같은 303 을 보낸다`() {
        val created = scenario.create(scenario.team())

        val response = success(created.setupId, "forged-state", "bk_fake_1", scenario.customerKeyOf(created))

        assertRedirect(response, created.setupId)
        assertThat(status(created.setupId)).isEqualTo(SetupStatus.CREATED)
    }

    @Test
    fun `다른 customerKey 는 거절하고 같은 303 을 보낸다`() {
        val created = scenario.create(scenario.team())

        val response = success(created.setupId, scenario.stateOf(created), "bk_fake_1", "other-customer")

        assertRedirect(response, created.setupId)
        assertThat(status(created.setupId)).isEqualTo(SetupStatus.CREATED)
    }

    @Test
    fun `같은 등록의 두 번째 callback 은 처음 받은 인증을 덮지 않는다`() {
        val created = scenario.create(scenario.team())
        val state = scenario.stateOf(created)
        val customerKey = scenario.customerKeyOf(created)
        success(created.setupId, state, "bk_fake_1", customerKey)
        val first = requireNotNull(setups.findById(created.setupId))

        assertRedirect(success(created.setupId, state, "bk_fake_2", customerKey), created.setupId)

        val second = requireNotNull(setups.findById(created.setupId))
        assertThat(second.status).isEqualTo(SetupStatus.AUTHORIZED)
        assertThat(second.callbackFingerprint).isEqualTo(first.callbackFingerprint)
        assertThat(second.returnedKeyCiphertext).isEqualTo(first.returnedKeyCiphertext)
    }

    @Test
    fun `실패 callback 은 시작 전 등록을 닫고 같은 화면으로 보낸다`() {
        val created = scenario.create(scenario.team())

        val response = given().config(noRedirect)
            .queryParam("setupId", created.setupId)
            .queryParam("state", scenario.stateOf(created))
            .queryParam("code", "PAY_PROCESS_CANCELED")
            .get("/v1/billing/returns/fail")
            .then().extract()

        assertRedirect(response, created.setupId)
        val setup = requireNotNull(setups.findById(created.setupId))
        assertThat(setup.status).isEqualTo(SetupStatus.CANCELED)
        assertThat(setup.failureCode).isEqualTo("PAY_PROCESS_CANCELED")
    }

    @Test
    fun `만료된 access 쿠키가 붙어 와도 401 이 아니라 callback 을 받는다`() {
        val created = scenario.create(scenario.team())

        val response = given().config(noRedirect).cookie(cookieName(), "expired.or.broken.token")
            .queryParam("setupId", created.setupId)
            .queryParam("state", scenario.stateOf(created))
            .queryParam("billingKey", "bk_fake_1")
            .queryParam("customerKey", scenario.customerKeyOf(created))
            .get("/v1/billing/returns/success")
            .then().extract()

        assertRedirect(response, created.setupId)
        assertThat(status(created.setupId)).isEqualTo(SetupStatus.AUTHORIZED)
    }

    @Test
    fun `너무 긴 빌링키는 저장소에 닿기 전에 거절하고 setupId 가 TSID 가 아니면 400 이다`() {
        val created = scenario.create(scenario.team())

        val oversized =
            success(created.setupId, scenario.stateOf(created), "a".repeat(513), scenario.customerKeyOf(created))
        assertRedirect(oversized, created.setupId)
        assertThat(status(created.setupId)).isEqualTo(SetupStatus.CREATED)

        given().config(noRedirect).queryParam("setupId", "not-a-tsid").queryParam("state", "x")
            .get("/v1/billing/returns/success")
            .then().statusCode(400)
    }

    private fun success(setupId: String, state: String, billingKey: String, customerKey: String) =
        given().config(noRedirect)
            .queryParam("setupId", setupId)
            .queryParam("state", state)
            .queryParam("billingKey", billingKey)
            .queryParam("customerKey", customerKey)
            .get("/v1/billing/returns/success")
            .then().extract()

    private fun assertRedirect(response: ExtractableResponse<Response>, setupId: String) {
        assertThat(response.statusCode()).isEqualTo(303)
        assertThat(response.header("Location")).isEqualTo("$webBaseUrl/billing/setups/$setupId")
        assertThat(response.header("Cache-Control")).isEqualTo("no-store")
        assertThat(response.header("Referrer-Policy")).isEqualTo("no-referrer")
    }

    private fun status(setupId: String) = requireNotNull(setups.findById(setupId)).status
}
