package com.heymoa.billing.application

import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingAnchor
import com.heymoa.billing.domain.BillingOutboxEvent
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.CycleKind
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.event.NotificationRequested
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/**
 * 승인 결과 TX. 잠금은 **root → cycle → attempt → grant** 다. 승인·root ACTIVE·cycle PAID·PAID 지급 하나가 한 TX 에 묶인다.
 *
 * - **PG 가 확정한 사실(승인·거절)은 claim 세대가 달라도 버리지 않는다.** 이미 같은 사실이 반영돼 있으면 무효과로 끝낸다(지급·승인 중복 없음)
 * - 승인이 확정됐지만 권한을 줄 수 없으면(청구 중단·새 권한 금지가 먼저 커밋됐다, cycle 이 닫혔다, 이미 유료다) 승인 사실과 cycle 금융
 *   사실만 남기고 지급·ACTIVE 전이를 하지 않는다. **같은 TX 에서** 보상 환불(COMPENSATION) 의도를 원 attempt·계약·금액으로 고정해
 *   남긴다(같은 승인에 효과 슬롯의 환불이 있으면 재사용). 공간·멤버를 읽지 않으므로 공간이 지워져도 환불 worker 가 끝까지 간다
 * - 첫 구매의 승인이 PG 에서 이미 전액 취소돼 있으면([ChargeApproved.canceled], 망취소·바깥 취소) 권한을 주지 않고 같은 보상 환불 길로
 *   간다. 환불은 PG 에서 이미 취소된 것을 조회로 확정해 끝나고 결제자에게 환불 완료 메일이 간다. 갱신의 취소 표시는 아직 보지 않는다
 * - 금액이 원 시도와 다르면 자동 보상으로 덮지 않고 수동 확인(`AMOUNT_MISMATCH`)만 세운다
 * - 결과 불명·조회 NotFound 는 이 작업자의 claim 일 때만 UNKNOWN 으로 두고 다음 조회 시각을 첫 전송 기준으로 잡는다
 *   ([BillingProperties.nextChargeLookupAt]). 시도에 남기는 코드가 둘을 가른다 — NotFound(PG 가 세 날짜 모두 「없다」고 답함)는 `PG_NOT_FOUND`,
 *   결과 불명(물어보지 못했거나 답을 못 읽음)은 `PG_RESULT_UNKNOWN`. 수동 확인은 집은 횟수가 아니라 첫 전송 뒤 시간으로 결제 이상 감시가
 *   세운다([WatchBillingHandler]). 그 뒤 확정 사실이 오면 수동 확인을 내린다([settle])
 * - 이미 SUCCEEDED 인 시도에 같은 결제 키·다른 금액의 승인이 오면 수동 확인(`AMOUNT_MISMATCH`)을 세운다
 */
@Component
class ApplyChargeResultHandler(
    private val subscriptions: SubscriptionRepository,
    private val cycles: CycleRepository,
    private val attempts: PaymentAttemptRepository,
    private val grants: EntitlementGrantRepository,
    private val refunds: RefundRepository,
    private val methods: PaymentMethodRepository,
    private val remoteTransactions: TransactionCollectionRepository,
    private val keyDeletion: BillingKeyDeletionHandler,
    private val members: WorkspaceMemberRepository,
    private val workspaces: WorkspaceRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val productEvents: ProductEvents,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
    private val metrics: BillingMetrics,
    private val outbox: OutboxEventRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun apply(attemptId: String, claimGeneration: Long, result: ChargeLookupResult, now: Instant) {
        transactionTemplate.executeWithoutResult {
            // root 를 잠그기 전에는 시도 엔티티를 올리지 않는다 — 판단은 잠근 뒤 처음 읽은 상태로만 한다
            val ref = attempts.findRefById(attemptId) ?: return@executeWithoutResult
            val root = requireNotNull(subscriptions.findByIdForUpdate(ref.subscriptionId))
            val cycle = requireNotNull(cycles.findByIdForUpdate(ref.cycleId))
            val attempt = requireNotNull(attempts.findByIdForUpdate(attemptId))
            withLogContext(LogContext.WORKSPACE_ID to root.workspaceId) {
                when (result) {
                    is ChargeApproved -> approved(root, cycle, attempt, result, now)
                    is ChargeDeclined -> declined(root, cycle, attempt, result, now)
                    is ChargeUnknown -> unknown(root, attempt, claimGeneration, UNKNOWN_CODE, now)
                    ChargeLookupResult.NotFound -> unknown(root, attempt, claimGeneration, NOT_FOUND_CODE, now)
                }
            }
        }
    }

    private fun approved(
        root: Subscription,
        cycle: Cycle,
        attempt: PaymentAttempt,
        result: ChargeApproved,
        now: Instant,
    ) {
        when (attempt.status) {
            AttemptStatus.SUCCEEDED -> {
                if (attempt.paymentKey != result.paymentKey) {
                    // 같은 주문에 다른 결제 키의 승인이 또 왔다 — 알림이 이 문구로 읽는다(harness/rules/logging.md)
                    log.warn(
                        "결제 이중 승인 의심: workspaceId={}, attemptId={}, orderId={}, reason=APPROVAL_MISMATCH",
                        root.workspaceId,
                        attempt.id,
                        attempt.orderId,
                    )
                    contradiction(root, attempt, "APPROVAL_MISMATCH")
                } else if (result.amountKrw != attempt.amountKrw) {
                    // 같은 승인인데 금액이 다르다. 영수증 주소를 보태기 전에 본다 — 모순인 응답의 값을 우리 기록에 싣지 않는다
                    contradiction(root, attempt, "AMOUNT_MISMATCH")
                } else if (attempt.recordReceiptUrl(result.receiptUrl)) {
                    // 운영자 확정처럼 주소 없이 확정된 시도에 뒤의 조회가 주소를 가져왔다
                    attempts.save(attempt)
                }
                return
            }

            AttemptStatus.FAILED -> {
                contradiction(root, attempt, "APPROVED_AFTER_DECLINE")
                return
            }

            else -> settle(attempt, now)
        }
        attempt.succeed(result.paymentKey, result.approvedAt, now, result.receiptUrl)
        metrics.charge(BillingMetrics.APPROVED)
        val renewal = cycle.kind == CycleKind.RENEWAL
        // 갱신은 예정 기간을 그대로 쓴다 — 늦게 성공해도 밀지 않는다. 첫 구매는 승인 시각으로 첫 기간을 잡는다
        val period = if (renewal) {
            requireNotNull(
                cycle.scheduledPeriod,
            )
        } else {
            BillingAnchor.firstPeriod(result.approvedAt)
        }
        val reason = when {
            result.amountKrw != attempt.amountKrw -> "amount_mismatch"

            !renewal && result.canceled -> "canceled_at_pg"

            root.chargeGeneration != attempt.chargeGenerationSnapshot || !root.acceptNewGrants -> "charges_halted"

            cycle.status != CycleStatus.OPEN -> "cycle_closed"

            renewal && !continuesInto(root, period) -> "period_moved"

            !renewal && root.status != SubscriptionStatus.FREE && root.status != SubscriptionStatus.ENDED ->
                "already_active"

            else -> null
        }
        if (cycle.status == CycleStatus.OPEN) cycles.save(cycle.apply { markPaid(period) })
        if (reason == "amount_mismatch") {
            attempt.flagManualReview("AMOUNT_MISMATCH")
            attempts.save(attempt)
            log.warn("결제 승인 권한 반영 보류: attemptId={}, cycleId={}, reason={}", attempt.id, cycle.id, reason)
            return
        }
        if (reason != null) {
            attempt.requireCompensation()
            val saved = attempts.save(attempt)
            val refund = compensate(saved, reason, now)
            log.warn(
                "결제 승인 권한 반영 보류: attemptId={}, cycleId={}, reason={}, refundId={}",
                attempt.id,
                cycle.id,
                reason,
                refund.id,
            )
            return
        }
        attempts.save(attempt)
        val cycleId = requireNotNull(cycle.id)
        val plan = cycle.planSnapshot
        if (renewal) {
            root.renew(period, cycleId)
        } else {
            root.activate(plan.planCode, plan.policyVersion, BillingAnchor.of(result.approvedAt), period, cycleId)
        }
        subscriptions.save(root)
        grants.save(
            EntitlementGrant.paid(
                requireNotNull(root.id),
                requireNotNull(attempt.id),
                period,
                plan.recordingAllowanceMinutes?.times(MS_PER_MINUTE),
                plan.policyVersion,
            ),
        )
        val payerUserId = methods.findById(attempt.paymentMethodId)?.payerUserId
        // 결제 완료 알림(Grafana → Slack)이 이 문구·키로 읽는다(harness/rules/logging.md). 승인을 처음 반영할 때만 지나므로 결제 하나에 한 줄이다
        log.info(
            "결제 승인 반영 완료: workspaceId={}, userId={}, attemptId={}, cycleId={}, kind={}, amountKrw={}, periodEnd={}",
            root.workspaceId,
            payerUserId,
            attempt.id,
            cycleId,
            cycle.kind,
            attempt.amountKrw,
            period.end,
        )
        payerUserId?.let {
            // 결제 완료 메일 의도(APP-1560). 승인을 처음 반영해 권한을 준 이 자리만 지나므로 시도 하나에 한 행이다 — 보상 환불로 간 승인은
            // 위에서 돌아가 쓰지 않는다. 결과와 한 TX 라 롤백되면 같이 없다. 다음 시도 시각은 벽시계다(복구·갱신 tick 은 미래 시각을 넘긴다)
            outbox.save(
                OutboxEvent.of(
                    eventType = BillingOutboxEvent.PAYMENT_COMPLETED_MAIL_REQUESTED.name,
                    aggregateId = requireNotNull(attempt.id),
                    payload = mapOf("attemptId" to attempt.id, "recipientUserId" to it),
                    now = clock.instant(),
                ),
            )
            productEvents.record(
                ProductEvent(
                    ProductEventName.BILLING_PAYMENT_APPROVED,
                    it,
                    root.workspaceId,
                    mapOf("kind" to cycle.kind.name.lowercase(), "amount_krw" to attempt.amountKrw),
                ),
            )
        }
    }

    /**
     * 갱신 기간이 root 의 지금 기간에 바로 이어지는가(미납 유예 중 포함). 그 사이 끝났거나(ENDED) 다른 결과가 기간을 옮겼으면 이 승인으로 권한을
     * 주지 않고, 이 거절로 미납 유예를 두지 않는다.
     */
    private fun continuesInto(root: Subscription, period: BillingPeriod): Boolean =
        (root.status == SubscriptionStatus.ACTIVE || root.status == SubscriptionStatus.PAST_DUE) &&
            root.currentPeriod?.end == period.start

    /** 같은 승인에 효과 슬롯의 환불이 이미 있으면 그것을 쓴다(origin 합산 슬롯 하나). 없으면 보상 환불 의도를 지금 실행 예정으로 남긴다. */
    private fun compensate(attempt: PaymentAttempt, reason: String, now: Instant): Refund =
        refunds.findEffectSlotByAttemptId(requireNotNull(attempt.id)) ?: refunds.save(
            Refund.compensation(
                attempt = attempt,
                idempotencyKey = newIdempotencyKey(),
                reasonCode = reason.uppercase(),
                runAt = now,
            ),
        )

    private fun declined(
        root: Subscription,
        cycle: Cycle,
        attempt: PaymentAttempt,
        result: ChargeDeclined,
        now: Instant,
    ) {
        when (attempt.status) {
            AttemptStatus.SUCCEEDED -> contradiction(root, attempt, "DECLINED_AFTER_APPROVAL")

            AttemptStatus.FAILED -> Unit

            else -> {
                // 결과 불명(markUnknown)이 남긴 코드는 확정 전까지 덮이지 않는다 — 첫 전송의 응답이면 null 이다. fail 이 덮기 전에 읽는다
                val toldPending =
                    attempt.errorCode in PENDING_CODES || result.code == ResolveChargeAttemptService.NOT_APPROVED_CODE
                settle(attempt, now)
                attempt.fail(sanitizeProviderCode(result.code), now)
                attempts.save(attempt)
                metrics.charge(BillingMetrics.DECLINED)
                log.info(
                    "결제 거절 반영 완료: workspaceId={}, attemptId={}, orderId={}, errorCode={}",
                    root.workspaceId,
                    attempt.id,
                    attempt.orderId,
                    attempt.errorCode,
                )
                methods.findById(attempt.paymentMethodId)?.let {
                    productEvents.record(
                        ProductEvent(
                            ProductEventName.BILLING_PAYMENT_DECLINED,
                            it.payerUserId,
                            root.workspaceId,
                            mapOf("kind" to cycle.kind.name.lowercase(), "reason" to declineReason(result)),
                        ),
                    )
                    // 결제 미승인 메일 의도(APP-1600). 「확인 중」을 본 첫 구매만이다 — 바로 받은 거절은 결과 화면이, 갱신은 미납 알림이 알린다.
                    // 시도가 처음 FAILED 가 되는 이 가지만 지나므로 시도 하나에 한 행이고, 결과와 한 TX 라 롤백되면 같이 없다
                    if (toldPending && cycle.kind == CycleKind.PURCHASE) {
                        outbox.save(
                            OutboxEvent.of(
                                eventType = BillingOutboxEvent.PAYMENT_NOT_APPROVED_MAIL_REQUESTED.name,
                                aggregateId = requireNotNull(attempt.id),
                                payload = mapOf("attemptId" to attempt.id, "recipientUserId" to it.payerUserId),
                                now = clock.instant(),
                            ),
                        )
                    }
                }
                if (cycle.status == CycleStatus.OPEN) closeDeclined(root, cycle, attempt, result, now)
            }
        }
    }

    /** 제품 사건의 거절 사유. 우리가 만든 코드 셋을 먼저 가르고, PG 거절은 어댑터가 정한 빌링키 없음 여부로 가른다. */
    private fun declineReason(result: ChargeDeclined) = when {
        result.code == ChargeAttemptHandler.NO_ACTIVE_METHOD -> "no_method"
        result.code == ResolveChargeAttemptService.NOT_APPROVED_CODE -> "operator"
        result.code == ChargeAttemptHandler.NET_CANCEL_NOT_FOUND -> "not_found"
        result.keyMissing -> "key_missing"
        else -> "card"
    }

    /**
     * 확정 거절의 반영(응답·조회 복구·운영자 확인·`NO_ACTIVE_METHOD` 가 모두 여기를 지난다). 그 카드는 지운다(빌링키 삭제 의도).
     * - 지금 기간에 이어지는 갱신이면 cycle 을 닫지 않고 root 를 미납 유예(PAST_DUE)로 둔다(APP-1623). 결과 대기 지급이 유예 끝까지 Pro 를 잇고,
     *   새 카드 등록이 같은 cycle 을 다시 청구한다. 처음 미납이 될 때만 ADMIN 마다 알림·메일을 낸다 — 유예 중 새 카드가 다시 거절되면 끝 시각도
     *   알림도 그대로다. 유예 끝 종료는 갱신 tick 이 한다([RenewSubscriptionHandler])
     * - 첫 구매(또는 이어지지 않는 갱신)는 그 회차의 끝이다 — cycle 을 닫고 다시 쓰려면 카드 등록부터 새로 시작한다
     * 결과를 **모르는** 시도는 여기 오지 않는다 — 조회 복구가 확정할 때까지 cycle 이 열려 있고 결과 대기 지급이 권한을 잇는다.
     */
    private fun closeDeclined(
        root: Subscription,
        cycle: Cycle,
        attempt: PaymentAttempt,
        result: ChargeDeclined,
        now: Instant,
    ) {
        val subscriptionId = requireNotNull(root.id)
        val cycleId = requireNotNull(cycle.id)
        val renewal = cycle.kind == CycleKind.RENEWAL
        val pastDue = renewal && continuesInto(root, requireNotNull(cycle.scheduledPeriod))
        var retrying = false
        if (!pastDue) {
            cycles.save(cycle.apply { abandon() })
            if (renewal) grants.revokeRenewalPending(subscriptionId, cycleId, now)
        } else {
            val firstDecline = root.status == SubscriptionStatus.ACTIVE
            if (firstDecline) root.markPastDue(now + properties.pastDueGrace)
            // 이 시도가 나가 있는 동안 새 카드가 발급됐으면 그 카드 청구는 slot_taken 으로 건너뛰었다. 여기서 새 카드로 이어 청구한다
            val handedOver = chargeNewerCard(root, cycle, attempt, now)
            retrying = !handedOver && scheduleAutoRetry(root, attempt, result, now)
            if (!retrying) root.clearAutoRetry()
            subscriptions.save(root)
            if (firstDecline) notifyDeclined(root, cycleId, autoRetry = retrying)
        }
        // 다시 청구할 카드는 남긴다. 그 밖에는 그 카드를 지운다 — 그 사이 새 카드가 등록돼 ACTIVE 면 거절된 카드만 지운다
        if (!retrying) {
            val active = methods.findActiveBySubscriptionId(subscriptionId)
            if (active != null && active.id != attempt.paymentMethodId) {
                keyDeletion.requestFor(subscriptionId, attempt.paymentMethodId, "declined", now)
            } else {
                keyDeletion.request(subscriptionId, "declined", now)
            }
        }
        log.info(
            "결제 거절 회차 반영 완료: workspaceId={}, subscriptionId={}, cycleId={}, kind={}, attemptId={}, pastDueEndsAt={}",
            root.workspaceId,
            subscriptionId,
            cycleId,
            cycle.kind,
            attempt.id,
            root.pastDueEndsAt,
        )
        if (retrying) {
            log.info(
                "결제 갱신 자동 재시도 예약 완료: workspaceId={}, subscriptionId={}, cycleId={}, attempt={}, runAt={}",
                root.workspaceId,
                subscriptionId,
                cycleId,
                root.autoRetries,
                root.autoRetryAt,
            )
        }
    }

    /**
     * 미납 유예 중인 갱신 거절을 같은 카드로 다시 청구할지 정하고 예약한다(APP-1629). 어댑터가 다시 청구해 볼 만하다고 표시한 거절이고, 청구를
     * 연 뒤 중단되지 않았고(세대), 횟수가 남았고, 다음 시각이 유예 끝 전일 때만이다. 예약만 하고 시도는 갱신 tick 이 그 시각에 만든다.
     */
    private fun scheduleAutoRetry(
        root: Subscription,
        attempt: PaymentAttempt,
        result: ChargeDeclined,
        now: Instant,
    ): Boolean {
        if (!result.retryable || root.haltedSince(attempt.chargeGenerationSnapshot)) return false
        // 갱신 tick 이 실행할 때와 같은 판정이다 — 해지 예약이면 실행하지 않을 재시도를 예약하거나 안내하지 않는다
        if (root.cancelAtPeriodEnd) return false
        if (root.autoRetries >= properties.renewalRetries) return false
        val at = now + properties.renewalRetryInterval
        val endsAt = root.pastDueEndsAt ?: return false
        if (at >= endsAt) return false
        root.scheduleAutoRetry(at)
        return true
    }

    /**
     * 거절된 시도가 나가 있는 동안 미납 회차에 새 카드가 ACTIVE 가 됐으면(발급 결과 반영은 슬롯이 차 청구를 건너뛰었다) 그 카드로 같은 회차의
     * 새 시도를 만든다(APP-1629). 이미 보낸 시도를 다시 보내지 않는다. 청구가 중단됐거나, 해지 예약이거나, 수동 확인이 걸렸거나, 다른 시도가
     * 슬롯을 쥐고 있으면 만들지 않는다. 실행 tick 이 집는다.
     */
    private fun chargeNewerCard(root: Subscription, cycle: Cycle, attempt: PaymentAttempt, now: Instant): Boolean {
        val newer = methods.findActiveBySubscriptionId(requireNotNull(root.id))
            ?.takeIf { it.id != attempt.paymentMethodId && it.contractId == root.activeContractId }
            ?: return false
        if (root.cancelAtPeriodEnd || !root.acceptNewGrants) return false
        val tried = attempts.findAllByCycleId(requireNotNull(cycle.id))
        if (tried.any { it.requiresManualReview || (it.id != attempt.id && it.status.holdsEffectSlot) }) return false
        val next = attempts.save(
            PaymentAttempt.prepare(
                cycle = cycle,
                method = newer,
                attemptNumber = (tried.maxOfOrNull { it.attemptNumber } ?: 0) + 1,
                orderId = newOrderId(),
                orderName = properties.plan.orderName,
                chargeGeneration = root.chargeGeneration,
                runAt = now,
            ),
        )
        log.info(
            "결제 갱신 새 카드 청구 예약 완료: workspaceId={}, cycleId={}, attemptId={}, declinedAttemptId={}",
            root.workspaceId,
            cycle.id,
            next.id,
            attempt.id,
        )
        return true
    }

    /**
     * 그 시점의 ADMIN 마다 앱 안 알림 하나와 메일 의도 하나(APP-1623). 알림 디스패처가 동기 리스너라 이 결과 TX 안에서 행이 생기고, 던지면 거절
     * 반영 전체가 롤백돼 복구 tick 이 다시 반영한다. 미납이 처음 될 때만 지나므로 갱신 cycle 하나에 수신자마다 한 번이다(중복 방지 키도 cycle id).
     */
    private fun notifyDeclined(root: Subscription, cycleId: String, autoRetry: Boolean) {
        val workspaceName = workspaces.findById(root.workspaceId)?.name
        members.findAllByWorkspaceId(root.workspaceId).filter { it.role == WorkspaceMemberRole.ADMIN }.forEach {
            eventPublisher.publishEvent(
                NotificationRequested(
                    kind = PAYMENT_DECLINED_NOTIFICATION,
                    recipientUserId = it.userId,
                    resourceId = cycleId,
                    payload = mapOf(
                        "workspaceId" to root.workspaceId,
                        "workspaceName" to workspaceName,
                        "autoRetry" to autoRetry,
                    ),
                    workspaceId = root.workspaceId,
                ),
            )
            outbox.save(
                OutboxEvent.of(
                    eventType = BillingOutboxEvent.PAYMENT_DECLINED_MAIL_REQUESTED.name,
                    aggregateId = cycleId,
                    payload = mapOf("cycleId" to cycleId, "recipientUserId" to it.userId),
                    now = clock.instant(),
                ),
            )
        }
    }

    private fun unknown(
        root: Subscription,
        attempt: PaymentAttempt,
        claimGeneration: Long,
        code: String,
        now: Instant,
    ) {
        if (attempt.status != AttemptStatus.PROCESSING || attempt.claimGeneration != claimGeneration) return
        attempt.markUnknown(properties.nextChargeLookupAt(attempt.firstDispatchedAt ?: now, now), code)
        attempts.save(attempt)
        metrics.charge(BillingMetrics.UNKNOWN)
        // manualReview=true 가 수동 확인으로 넘어간 것이다 — 알림이 이 문구로 읽는다(harness/rules/logging.md). reason 이 「PG 가 없다고
        // 답함(PG_NOT_FOUND)」과 「물어보지 못함(PG_RESULT_UNKNOWN)」을 가른다
        log.warn(
            "결제 승인 결과 불명: workspaceId={}, attemptId={}, orderId={}, attempt={}, manualReview={}, reason={}",
            root.workspaceId,
            attempt.id,
            attempt.orderId,
            claimGeneration,
            attempt.requiresManualReview,
            code,
        )
    }

    /**
     * 늦게 온 확정 사실을 전이표 안에서 반영한다 — UNKNOWN 은 PROCESSING 을 거쳐서만 확정된다. 일반 복구와 거래 대사가 모두 여기를 지난다.
     * 결과 불명 때 세운 수동 확인(조회 한도·대사 조회 한도)은 확정 사실이 왔으니 내린다. 원격 거래가 모순으로 격리된 시도는 사람이 보도록
     * 남긴다. 금액 모순은 이 뒤에 다시 세운다.
     */
    private fun settle(attempt: PaymentAttempt, now: Instant) {
        if (attempt.status != AttemptStatus.PROCESSING) attempt.claim(now + properties.lease)
        if (attempt.requiresManualReview && !remoteTransactions.existsContradictionFor(requireNotNull(attempt.id))) {
            attempt.clearManualReview()
        }
    }

    private fun contradiction(root: Subscription, attempt: PaymentAttempt, code: String) {
        attempt.flagManualReview(code)
        attempts.save(attempt)
        // 사람이 볼 때까지 같은 회차를 더 청구하지 않는다 — 예약된 자동 재시도를 지운다(아직 안 보낸 시도는 전송 기록 TX 가 막는다)
        if (root.autoRetryAt != null) subscriptions.save(root.apply { clearAutoRetry() })
        log.warn(
            "결제 결과 모순 격리: workspaceId={}, attemptId={}, orderId={}, reason={}",
            root.workspaceId,
            attempt.id,
            attempt.orderId,
            code,
        )
    }

    companion object {
        private const val MS_PER_MINUTE = 60_000L

        /** 물어보지 못했거나(통신 실패·5xx) 답을 읽지 못했다. */
        const val UNKNOWN_CODE = "PG_RESULT_UNKNOWN"

        /** PG 가 주문을 찾는 모든 날짜에서 「없다」고 답했다. 승인이 없다는 증거는 아니다(늦게 잡힐 수 있다) — 결과 불명과 같은 길로 간다. */
        const val NOT_FOUND_CODE = "PG_NOT_FOUND"

        /** 결과 불명으로 남긴 코드. 이 코드가 남은 시도의 고객은 「결제 결과 확인이 지연되고 있습니다」를 봤다. */
        private val PENDING_CODES = setOf(UNKNOWN_CODE, NOT_FOUND_CODE)

        /** 알림 정책 표(`NotificationKind`)의 이름. billing 은 알림 도메인을 import 하지 않는다. */
        private const val PAYMENT_DECLINED_NOTIFICATION = "SUBSCRIPTION_PAYMENT_DECLINED"
    }
}
