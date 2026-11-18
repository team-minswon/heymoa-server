package com.heymoa.shared.infra

import com.heymoa.shared.domain.BillingProvider
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration
import java.time.Instant

@ConfigurationProperties("billing")
data class BillingProperties(
    val enforcedWorkspaceIds: Set<String> = emptySet(),
    val defaultProvider: BillingProvider = BillingProvider.FAKE,
    val plan: Plan = Plan(),
    val free: Free = Free(),
    val agreementVersion: String = "BILLING_TEST_V1",
    val setupTtl: Duration = Duration.ofMinutes(30),
    val lease: Duration = Duration.ofMinutes(2),
    val unknownRecheck: Duration = Duration.ofMinutes(1),
    val unknownAlertAfter: Duration = Duration.ofMinutes(10),
    val chargeFastLookupInterval: Duration = Duration.ofSeconds(5),
    /** 승인 읽기 시간 초과(나이스페이 문서 30초)에 조회 30초를 더했습니다. 이보다 이르면 처리 중인 승인을 「없다」로 닫을 수 있습니다. */
    val netCancelAfter: Duration = Duration.ofSeconds(60),
    /** 나이스페이는 승인 뒤 1시간이 지난 망취소를 받지 않습니다. */
    val netCancelWindow: Duration = Duration.ofHours(1),
    val recoveryClaimLimit: Long = 20,
    val claimBatchSize: Int = 10,
    val tick: Tick = Tick(),
    val renewalGap: Duration = Duration.ofMinutes(5),
    val renewalOverdueAfter: Duration = Duration.ofHours(24),
    val pastDueGrace: Duration = Duration.ofDays(3),
    val renewalRetries: Int = 2,
    val renewalRetryInterval: Duration = Duration.ofDays(1),
    val watch: Watch = Watch(),
    val cardAttempt: CardAttempt = CardAttempt(),
) {
    init {
        require(claimBatchSize > 0 && recoveryClaimLimit > 0) { "billing.claim-batch-size 는 양수여야 합니다: $claimBatchSize" }
        require(!lease.isNegative && !lease.isZero && !setupTtl.isNegative && !setupTtl.isZero)
        require(!unknownRecheck.isNegative && !unknownRecheck.isZero) { "billing.unknown-recheck 는 양수여야 합니다" }
        require(unknownAlertAfter >= unknownRecheck) {
            "billing.unknown-alert-after 는 billing.unknown-recheck 이상이어야 합니다"
        }
        require(
            !chargeFastLookupInterval.isNegative && !chargeFastLookupInterval.isZero &&
                chargeFastLookupInterval < netCancelAfter,
        ) {
            "billing.charge-fast-lookup-interval 은 양수이고 billing.net-cancel-after 보다 짧아야 합니다"
        }
        require(netCancelAfter < unknownRecheck.multipliedBy(CHARGE_LOOKUP_STEPS.first())) {
            "billing.net-cancel-after 는 billing.unknown-recheck × ${CHARGE_LOOKUP_STEPS.first()} 보다 짧아야 합니다"
        }
        require(netCancelAfter < netCancelWindow) {
            "billing.net-cancel-after 는 billing.net-cancel-window 보다 짧아야 합니다"
        }
        require(!pastDueGrace.isNegative && !pastDueGrace.isZero) { "billing.past-due-grace 는 양수여야 합니다" }
        require(renewalRetries >= 0 && !renewalRetryInterval.isNegative && !renewalRetryInterval.isZero) {
            "billing.renewal-retries 는 0 이상, billing.renewal-retry-interval 은 양수여야 합니다"
        }
        require(renewalRetryInterval.multipliedBy(renewalRetries.toLong()) < pastDueGrace) {
            "자동 재시도(billing.renewal-retry-interval × billing.renewal-retries)는 billing.past-due-grace 안에 끝나야 합니다"
        }
        require(renewalGap >= tick.renewInterval) { "billing.renewal-gap 은 갱신 tick 간격 이상이어야 합니다" }
        require(renewalOverdueAfter >= renewalGap) { "billing.renewal-overdue-after 는 billing.renewal-gap 이상이어야 합니다" }
        require(ALL_WORKSPACES !in enforcedWorkspaceIds || enforcedWorkspaceIds.size == 1) {
            "billing.enforced-workspace-ids 는 `*` 하나이거나 공간 id 목록이어야 합니다(섞을 수 없습니다)"
        }
    }

    fun enforces(workspaceId: String): Boolean =
        ALL_WORKSPACES in enforcedWorkspaceIds || workspaceId in enforcedWorkspaceIds

    fun recheckAfter(claimGeneration: Long): Duration = unknownRecheck.multipliedBy(claimGeneration.coerceIn(1, 10))

    fun nextChargeLookupAt(dispatchedAt: Instant, now: Instant, fast: Boolean): Instant {
        val elapsed = Duration.between(dispatchedAt, now)
        val next = dispatchedAt + ((if (fast) fastLookupAfter(elapsed) else null) ?: slowLookupAfter(elapsed))
        return listOf(dispatchedAt + unknownAlertAfter, dispatchedAt + netCancelWindow)
            .filter { now < it && it < next }
            .minOrNull() ?: next
    }

    private fun fastLookupAfter(elapsed: Duration): Duration? = if (elapsed < netCancelAfter) {
        minOf(chargeFastLookupInterval.multipliedBy(elapsed.dividedBy(chargeFastLookupInterval) + 1), netCancelAfter)
    } else {
        null
    }

    private fun slowLookupAfter(elapsed: Duration): Duration {
        val units = elapsed.dividedBy(unknownRecheck)
        val step = CHARGE_LOOKUP_STEPS.firstOrNull { it > units } ?: ((units / LAST_STEP + 1) * LAST_STEP)
        return unknownRecheck.multipliedBy(step)
    }

    data class Plan(
        val code: String = "PRO",
        val policyVersion: String = "TEST_MONTHLY_V1",
        val amountKrw: Long = 24_900,
        val orderName: String = "HeyMoa 월 구독(시험)",
    ) {
        init {
            require(amountKrw > 0) { "billing.plan 금액은 양수여야 합니다" }
        }
    }

    data class Free(
        val code: String = "FREE",
        val recordingAllowanceMinutes: Long = 1_200,
        val policyVersion: String = "FREE_V1",
    )

    data class Tick(val renewInterval: Duration = Duration.ofMinutes(1))

    data class Watch(
        val staleAfter: Duration = Duration.ofMinutes(15),
        val repeatEvery: Duration = Duration.ofHours(1),
        val policyEndedWithin: Duration = Duration.ofHours(24),
    ) {
        init {
            val positive = !staleAfter.isNegative && !staleAfter.isZero
            require(positive && !repeatEvery.isNegative && !policyEndedWithin.isNegative) {
                "billing.watch.* 는 양수여야 합니다"
            }
        }
    }

    data class CardAttempt(
        val perUser: Int = 5,
        val userWindow: Duration = Duration.ofMinutes(10),
        val perWorkspace: Int = 10,
        val workspaceWindow: Duration = Duration.ofHours(1),
    ) {
        init {
            require(perUser > 0 && perWorkspace > 0 && !userWindow.isNegative && !userWindow.isZero) {
                "billing.card-attempt.* 는 양수여야 합니다"
            }
            require(!workspaceWindow.isNegative && !workspaceWindow.isZero) {
                "billing.card-attempt.workspace-window 는 양수여야 합니다"
            }
        }
    }

    companion object {
        private val CHARGE_LOOKUP_STEPS = listOf(3L, 6L, 10L)
        private const val LAST_STEP = 10L

        const val ALL_WORKSPACES = "*"
    }
}
