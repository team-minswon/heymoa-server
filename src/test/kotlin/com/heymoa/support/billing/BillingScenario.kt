package com.heymoa.support.billing

import com.heymoa.billing.application.CreateBillingSetupService
import com.heymoa.billing.application.GetMyBillingSetupService
import com.heymoa.billing.application.SubmitBillingCardService
import com.heymoa.billing.application.dto.BillingSetupCreated
import com.heymoa.billing.application.dto.BillingSetupStatusResult
import com.heymoa.billing.application.dto.CreateBillingSetupCommand
import com.heymoa.billing.application.dto.SubmitBillingCardCommand
import com.heymoa.billing.domain.CardCredentials
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Component
import java.util.UUID

@Component
class BillingScenario(
    private val fixtures: Fixtures,
    private val enforced: EnforcedBillingWorkspaces,
    private val createSetup: CreateBillingSetupService,
    private val submitCard: SubmitBillingCardService,
    private val getSetup: GetMyBillingSetupService,
) {
    data class Team(val workspaceId: String, val name: String, val adminIds: List<String>, val memberId: String) {
        val adminId: String get() = adminIds.first()
    }

    fun team(admins: Int = 1, enforce: Boolean = true): Team {
        val workspace = fixtures.workspace(WORKSPACE_NAME)
        val workspaceId = requireNotNull(workspace.id)
        if (enforce) enforced.enforce(workspaceId)
        val adminIds = List(admins) { fixtures.member(workspace, fixtures.user(), WorkspaceMemberRole.ADMIN).userId }
        val memberId = fixtures.member(workspace, fixtures.user(), WorkspaceMemberRole.MEMBER).userId
        return Team(workspaceId, WORKSPACE_NAME, adminIds, memberId)
    }

    fun create(
        team: Team,
        userId: String = team.adminId,
        requestKey: String = UUID.randomUUID().toString(),
        purpose: SetupPurpose = SetupPurpose.PURCHASE,
    ): BillingSetupCreated = createSetup(
        CreateBillingSetupCommand(team.workspaceId, userId, purpose, requestKey, PRODUCT_VERSION, AGREEMENT_VERSION),
    )

    fun submit(team: Team, setupId: String, userId: String = team.adminId): BillingSetupStatusResult =
        submitCard(SubmitBillingCardCommand(team.workspaceId, userId, setupId, card()))

    fun status(team: Team, setupId: String, userId: String = team.adminId): BillingSetupStatusResult =
        getSetup(userId, setupId)

    fun completed(team: Team, userId: String = team.adminId): String {
        val created = create(team, userId)
        submit(team, created.setupId, userId)
        return created.setupId
    }

    companion object {
        const val PRODUCT_VERSION = "TEST_MONTHLY_V1"
        const val AGREEMENT_VERSION = "BILLING_TEST_V1"

        const val WORKSPACE_NAME = "결제팀"

        const val CARD_NUMBER = "4111111111111111"
        const val CARD_PASSWORD_PREFIX = "47"

        fun card() = CardCredentials(CARD_NUMBER, "12", "30", "800101", CARD_PASSWORD_PREFIX)
    }
}
