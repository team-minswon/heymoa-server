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

/**
 * 결제 시험의 앞 단계(집행 공간·ADMIN 만들기 → 등록 → 카드 제출)를 조립한다. 행은 [Fixtures] 조각이 만들고, 결제 행은 실제 유스케이스가
 * 만든다 — 이 흐름 자체가 시험 대상의 입력이라 billing 표를 직접 저장하지 않는다.
 */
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

    /** 카드를 제출한다. 발급은 이 호출 안에서 끝나고 첫 승인은 tick 이 보낸다. */
    fun submit(team: Team, setupId: String, userId: String = team.adminId): BillingSetupStatusResult =
        submitCard(SubmitBillingCardCommand(team.workspaceId, userId, setupId, card()))

    /** 등록자가 보는 등록 상태. */
    fun status(team: Team, setupId: String, userId: String = team.adminId): BillingSetupStatusResult =
        getSetup(userId, setupId)

    /** 등록 → 카드 제출까지. 승인은 tick 이 한다. 등록 id 를 돌려준다. */
    fun completed(team: Team, userId: String = team.adminId): String {
        val created = create(team, userId)
        submit(team, created.setupId, userId)
        return created.setupId
    }

    companion object {
        const val PRODUCT_VERSION = "TEST_MONTHLY_V1"
        const val AGREEMENT_VERSION = "BILLING_TEST_V1"

        /** 나가기·삭제가 확인 입력으로 다시 보는 이름. */
        const val WORKSPACE_NAME = "결제팀"

        /** 널리 알려진 시험 카드번호(Luhn 이 맞다). 카드 정보가 어디에도 남지 않는지 볼 때 이 값을 찾는다. */
        const val CARD_NUMBER = "4111111111111111"
        const val CARD_PASSWORD_PREFIX = "47"

        fun card() = CardCredentials(CARD_NUMBER, "12", "30", "800101", CARD_PASSWORD_PREFIX)
    }
}
