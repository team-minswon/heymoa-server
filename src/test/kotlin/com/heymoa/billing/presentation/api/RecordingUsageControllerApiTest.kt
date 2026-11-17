package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.billing.application.RunBillingTickService
import com.heymoa.billing.application.invoke
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.user.application.UserRepository
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock

class RecordingUsageControllerApiTest(
    private val scenario: BillingScenario,
    private val users: UserRepository,
    private val usage: RecordingUsagePort,
    private val runBillingTickService: RunBillingTickService,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
    private val clock: Clock,
) : AbstractApiTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @Test
    fun `사용량 조회는 비멤버 404 이고 멤버와 ADMIN 은 이번 달 Free 사용량을 본다`() {
        val team = scenario.team()
        val outsider = scenario.team().adminId

        authed(outsider).get(usage(team)).then().statusCode(404).body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
        listOf(team.memberId, team.adminId).forEach {
            authed(it).get(usage(team)).then().statusCode(200)
                .body("data.enforced", equalTo(true))
                .body("data.periodKind", equalTo("FREE"))
                .body("data.allowanceMinutes", equalTo(1_200))
        }
    }

    @Test
    fun `사용이 제공량과 같으면 남은 양은 0 이다`() {
        val team = scenario.team()
        val allowance = useUpTo(team) { it }

        authed(team.memberId).get(usage(team)).then().statusCode(200)
            .body("data.usedSamples", equalTo(allowance.toInt()))
            .body("data.remainingSamples", equalTo(0))
            .body("data.remainingMinutes", equalTo(0))
    }

    @Test
    fun `사용이 제공량을 넘어도 남은 양은 음수가 아니라 0 이다`() {
        val team = scenario.team()
        val allowance = useUpTo(team) { it + ONE_MINUTE }

        authed(team.memberId).get(usage(team)).then().statusCode(200)
            .body("data.usedSamples", equalTo((allowance + ONE_MINUTE).toInt()))
            .body("data.remainingSamples", equalTo(0))
            .body("data.remainingMinutes", equalTo(0))
    }

    @Test
    fun `분은 샘플을 내림해 답한다`() {
        val team = scenario.team()
        val allowance = useUpTo(team) { 2 * ONE_MINUTE - 1 }

        authed(team.memberId).get(usage(team)).then().statusCode(200)
            .body("data.usedMinutes", equalTo(1))
            .body("data.remainingSamples", equalTo((allowance - 2 * ONE_MINUTE + 1).toInt()))
            .body("data.remainingMinutes", equalTo((allowance / ONE_MINUTE - 2).toInt()))
    }

    @Test
    fun `유료 기간은 무제한이라 제공량과 남은 양이 없다`() {
        val team = scenario.team()
        scenario.completed(team)
        runBillingTickService()

        authed(team.memberId).get(usage(team)).then().statusCode(200)
            .body("data.periodKind", equalTo("PAID"))
            .body("data.unlimited", equalTo(true))
            .body("data.allowanceSamples", nullValue())
            .body("data.remainingSamples", nullValue())
            .body("data.allowanceMinutes", nullValue())
            .body("data.remainingMinutes", nullValue())
            .body("data.usedSamples", equalTo(0))
    }

    private fun useUpTo(team: BillingScenario.Team, used: (Long) -> Long): Long {
        val periodId = requireNotNull(usage.prepare(team.workspaceId, clock.instant())).usagePeriodId
        val allowance = requireNotNull(
            jdbcTemplate.queryForObject(
                "select allowance_samples from billing_usage_periods where id = ?",
                Long::class.java,
                periodId,
            ),
        )
        jdbcTemplate.update("update billing_usage_periods set used_samples = ? where id = ?", used(allowance), periodId)
        return allowance
    }

    private fun authed(userId: String) =
        given().cookie(cookieName(), accessToken(requireNotNull(users.findById(userId))))

    private fun usage(team: BillingScenario.Team) = "/v1/workspaces/${team.workspaceId}/billing/usage"

    companion object {
        private const val ONE_MINUTE = 60 * 16_000L
    }
}
