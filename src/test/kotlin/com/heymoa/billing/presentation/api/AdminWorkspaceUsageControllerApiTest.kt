package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.ListAdminWorkspaceUsageService
import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.billing.application.RunBillingTickService
import com.heymoa.billing.application.invoke
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.Operators
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.log.LogCapture
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock

class AdminWorkspaceUsageControllerApiTest(
    private val fixtures: Fixtures,
    private val operators: Operators,
    private val scenario: BillingScenario,
    private val users: UserRepository,
    private val usage: RecordingUsagePort,
    private val runBillingTickService: RunBillingTickService,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
    private val clock: Clock,
) : AbstractApiTest() {
    private lateinit var operator: User

    @BeforeEach
    fun setUp() {
        pg.reset()
        operators.clear()
        operator = fixtures.user(name = "운영자", email = "operator@example.com")
        operators.allow(requireNotNull(operator.id))
    }

    private fun list(query: String = ""): ValidatableResponse =
        given().cookie(cookieName(), accessToken(operator)).get("/v1/admin/workspaces/usage$query").then()

    private fun userView(team: BillingScenario.Team): Map<String, Any?> =
        given().cookie(cookieName(), accessToken(requireNotNull(users.findById(team.memberId))))
            .get("/v1/workspaces/${team.workspaceId}/billing/usage").then().statusCode(200)
            .extract().path("data")

    private fun adminView(workspaceId: String): Map<String, Any?> {
        val workspaces = list("?limit=500").statusCode(200).extract().path<List<Map<String, Any?>>>("data.workspaces")
        return workspaces.single { it["workspaceId"] == workspaceId }
    }

    @Suppress("UNCHECKED_CAST")
    private fun adminUsage(workspaceId: String): Map<String, Any?> =
        adminView(workspaceId)["usage"] as Map<String, Any?>

    private fun useSamples(team: BillingScenario.Team, samples: Long) {
        val periodId = requireNotNull(usage.prepare(team.workspaceId, clock.instant())).usagePeriodId
        jdbcTemplate.update("update billing_usage_periods set used_samples = ? where id = ?", samples, periodId)
    }

    @Test
    fun `운영자 조회의 사용량은 사용자 화면의 결제 사용량과 같다`() {
        val free = scenario.team()
        useSamples(free, 3 * ONE_MINUTE + 7)
        val paid = scenario.team()
        scenario.completed(paid)
        runBillingTickService()
        val notEnforced = scenario.team(enforce = false)

        listOf(free, paid, notEnforced).forEach { team ->
            assertThat(adminUsage(team.workspaceId)).isEqualTo(userView(team))
        }

        assertThat(adminUsage(free.workspaceId))
            .containsEntry("periodKind", "FREE")
            .containsEntry("usedSamples", (3 * ONE_MINUTE + 7).toInt())
            .containsEntry("usedMinutes", 3)
        assertThat(adminUsage(paid.workspaceId))
            .containsEntry("periodKind", "PAID")
            .containsEntry("unlimited", true)
        assertThat(adminUsage(notEnforced.workspaceId)).containsEntry("enforced", false)
    }

    @Test
    fun `워크스페이스마다 이름 생성일과 참여자의 이름 이메일 역할 참여일을 준다`() {
        val team = scenario.team()

        val workspace = adminView(team.workspaceId)

        assertThat(workspace["name"]).isEqualTo(BillingScenario.WORKSPACE_NAME)
        assertThat(workspace["createdAt"]).isNotNull()
        @Suppress("UNCHECKED_CAST")
        val members = workspace["members"] as List<Map<String, Any?>>
        assertThat(members.map { it["userId"] }).containsExactlyInAnyOrder(team.adminId, team.memberId)
        val admin = members.single { it["userId"] == team.adminId }
        assertThat(admin["role"]).isEqualTo("ADMIN")
        assertThat(admin["email"]).isEqualTo(users.findById(team.adminId)?.email)
        assertThat(admin["name"]).isEqualTo(users.findById(team.adminId)?.name)
        assertThat(admin["joinedAt"]).isNotNull()
        assertThat(members.single { it["userId"] == team.memberId }["role"]).isEqualTo("MEMBER")
    }

    @Test
    fun `생성 최신순으로 한 쪽씩 주고 다음 쪽 커서를 준다`() {
        val older = scenario.team()
        val newer = scenario.team()

        val first = list("?limit=1").statusCode(200)
            .body("data.workspaces.size()", equalTo(1))
            .body("data.workspaces[0].workspaceId", equalTo(newer.workspaceId))
            .body("data.hasMore", equalTo(true))
            .body("data.nextId", equalTo(newer.workspaceId))
            .extract()
        val nextCreatedAt = first.path<String>("data.nextCreatedAt")

        list("?limit=1&afterCreatedAt=$nextCreatedAt&afterId=${newer.workspaceId}").statusCode(200)
            .body("data.workspaces[0].workspaceId", equalTo(older.workspaceId))
            .body("data.hasMore", equalTo(false))
            .body("data.nextCreatedAt", nullValue())
            .body("data.nextId", nullValue())
    }

    @Test
    fun `쪽 크기는 1 에서 500 까지다`() {
        list("?limit=0").statusCode(400)
        list("?limit=501").statusCode(400)
        list("?limit=500").statusCode(200)
    }

    @Test
    fun `운영자가 아니면 없는 경로와 같은 404 다`() {
        val team = scenario.team()

        given().cookie(cookieName(), accessToken(requireNotNull(users.findById(team.adminId))))
            .get("/v1/admin/workspaces/usage").then().statusCode(404).body("error.code", equalTo("NOT_FOUND"))
    }

    @Test
    fun `감사 로그는 운영자 id 와 건수만 싣고 이름·이메일은 싣지 않는다`() {
        val team = scenario.team()
        val admin = requireNotNull(users.findById(team.adminId))

        LogCapture(ListAdminWorkspaceUsageService::class).use { logs ->
            list().statusCode(200)

            assertThat(logs.lines("운영자 조회 완료"))
                .containsExactly("운영자 조회 완료: userId=${operator.id}, target=workspaces-usage, count=1, memberCount=2")
            assertThat(logs.messages().joinToString("\n"))
                .doesNotContain(admin.email, BillingScenario.WORKSPACE_NAME, "operator@example.com")
        }
    }

    private companion object {
        const val ONE_MINUTE = 60 * 16_000L
    }
}
