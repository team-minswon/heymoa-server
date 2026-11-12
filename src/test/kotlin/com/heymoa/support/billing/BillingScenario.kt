package com.heymoa.support.billing

import com.heymoa.billing.application.CompleteBillingSetupService
import com.heymoa.billing.application.CreateBillingSetupService
import com.heymoa.billing.application.ReceiveBillingCallbackService
import com.heymoa.billing.application.dto.BillingCallbackOutcome
import com.heymoa.billing.application.dto.BillingCallbackReceived
import com.heymoa.billing.application.dto.BillingSetupCreated
import com.heymoa.billing.application.dto.CompleteBillingSetupCommand
import com.heymoa.billing.application.dto.CreateBillingSetupCommand
import com.heymoa.billing.application.dto.ReceiveBillingCallbackCommand
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * 결제 시험의 앞 단계(집행 공간·ADMIN 만들기 → 등록 → 인증 callback → complete)를 조립한다. 행은 [Fixtures] 조각이 만들고, 결제 행은
 * 실제 유스케이스가 만든다 — 이 흐름 자체가 시험 대상의 입력이라 billing 표를 직접 저장하지 않는다.
 */
@Component
class BillingScenario(
    private val fixtures: Fixtures,
    private val enforced: EnforcedBillingWorkspaces,
    private val createSetup: CreateBillingSetupService,
    private val callback: ReceiveBillingCallbackService,
    private val complete: CompleteBillingSetupService,
    private val pg: ScriptedBillingProvider,
) {
    data class Team(val workspaceId: String, val name: String, val adminIds: List<String>, val memberId: String) {
        val adminId: String get() = adminIds.first()
    }

    /** 공간 하나·ADMIN [admins] 명·MEMBER 한 명. [enforce] 면 집행 대상에 넣는다. */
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

    fun stateOf(created: BillingSetupCreated): String =
        requireNotNull(requireNotNull(created.registration).redirectUrl).substringAfter("state=")

    fun customerKeyOf(created: BillingSetupCreated): String =
        requireNotNull(requireNotNull(created.registration).parameters["customerKey"])

    /**
     * 브라우저가 PG 에서 카드를 등록하고 [billingKey] 를 들고 돌아온다(D04 5번). 같은 카드면 같은 키를 넘긴다 — PG 대역에도 등록해
     * 지웠던 키가 다시 확인되게 한다.
     */
    fun authorize(
        created: BillingSetupCreated,
        billingKey: String = "bk-" + UUID.randomUUID(),
    ): BillingCallbackReceived {
        pg.register(billingKey)
        return callback(
            ReceiveBillingCallbackCommand(
                created.setupId,
                stateOf(created),
                BillingCallbackOutcome.SUCCESS,
                billingKey,
                customerKeyOf(created),
                null,
            ),
        )
    }

    /** 등록 → 인증 → complete 까지. 확인·승인은 tick 이 한다. 등록 id 를 돌려준다. */
    fun completed(team: Team, userId: String = team.adminId, billingKey: String = "bk-" + UUID.randomUUID()): String {
        val created = create(team, userId)
        authorize(created, billingKey)
        complete(CompleteBillingSetupCommand(team.workspaceId, userId, created.setupId))
        return created.setupId
    }

    companion object {
        const val PRODUCT_VERSION = "TEST_MONTHLY_V1"
        const val AGREEMENT_VERSION = "BILLING_TEST_V1"

        /** 나가기·삭제가 확인 입력으로 다시 보는 이름. */
        const val WORKSPACE_NAME = "결제팀"
    }
}
