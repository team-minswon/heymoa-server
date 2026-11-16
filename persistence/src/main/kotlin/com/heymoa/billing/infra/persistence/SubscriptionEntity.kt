package com.heymoa.billing.infra.persistence

import com.heymoa.billing.domain.BillingAnchor
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** 구독 root 의 JPA 매핑이다. 규칙은 [Subscription] 이 갖고, 여기는 anchor·기간을 열 쌍으로 펴서 옮긴다. */
@Entity
@Table(name = "billing_subscriptions")
class SubscriptionEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val workspaceId: String,
    @Column(length = 100, nullable = false, updatable = false)
    val workspaceNameSnapshot: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 13)
    var activeContractId: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: SubscriptionStatus = SubscriptionStatus.FREE
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    var closedReason: SubscriptionClosedReason? = null
        protected set

    @Column(length = 40)
    var planCode: String? = null
        protected set

    @Column(length = 40)
    var policyVersion: String? = null
        protected set

    @Column(nullable = false)
    var nextCycleNumber: Long = 1
        protected set

    @Column
    var billingAnchorDay: Short? = null
        protected set

    @Column
    var billingAnchorLocalTime: LocalTime? = null
        protected set

    @Column(length = 40)
    var billingZone: String? = null
        protected set

    @Column
    var currentPeriodStart: Instant? = null
        protected set

    @Column
    var currentPeriodEnd: Instant? = null
        protected set

    @Column(length = 13)
    var currentPaidCycleId: String? = null
        protected set

    @Column(nullable = false)
    var cancelAtPeriodEnd: Boolean = false
        protected set

    @Column(nullable = false)
    var acceptNewGrants: Boolean = true
        protected set

    @Column(nullable = false)
    var chargeGeneration: Long = 0
        protected set

    @Column(nullable = false)
    var version: Long = 0
        protected set

    @Column
    var pastDueEndsAt: Instant? = null
        protected set

    @Column
    var autoRetryAt: Instant? = null
        protected set

    @Column(nullable = false)
    var autoRetries: Int = 0
        protected set

    fun reflect(model: Subscription) {
        activeContractId = model.activeContractId
        status = model.status
        closedReason = model.closedReason
        planCode = model.planCode
        policyVersion = model.policyVersion
        nextCycleNumber = model.nextCycleNumber
        billingAnchorDay = model.anchor?.dayOfMonth?.toShort()
        billingAnchorLocalTime = model.anchor?.localTime
        billingZone = model.anchor?.zone?.id
        currentPeriodStart = model.currentPeriod?.start
        currentPeriodEnd = model.currentPeriod?.end
        currentPaidCycleId = model.currentPaidCycleId
        cancelAtPeriodEnd = model.cancelAtPeriodEnd
        acceptNewGrants = model.acceptNewGrants
        chargeGeneration = model.chargeGeneration
        version = model.version
        pastDueEndsAt = model.pastDueEndsAt
        autoRetryAt = model.autoRetryAt
        autoRetries = model.autoRetries
    }

    fun toDomain(): Subscription {
        val anchorDay = billingAnchorDay
        val anchorTime = billingAnchorLocalTime
        val zone = billingZone
        val periodStart = currentPeriodStart
        val periodEnd = currentPeriodEnd
        return Subscription.restore(
            id = requireNotNull(id) { "저장되지 않은 구독 엔티티는 도메인 모델로 옮길 수 없습니다" },
            workspaceId = workspaceId,
            workspaceNameSnapshot = workspaceNameSnapshot,
            activeContractId = activeContractId,
            status = status,
            closedReason = closedReason,
            planCode = planCode,
            policyVersion = policyVersion,
            nextCycleNumber = nextCycleNumber,
            anchor = if (anchorDay != null && anchorTime != null && zone != null) {
                BillingAnchor(anchorDay.toInt(), anchorTime, ZoneId.of(zone))
            } else {
                null
            },
            currentPeriod = if (periodStart != null &&
                periodEnd != null
            ) {
                BillingPeriod(periodStart, periodEnd)
            } else {
                null
            },
            currentPaidCycleId = currentPaidCycleId,
            cancelAtPeriodEnd = cancelAtPeriodEnd,
            acceptNewGrants = acceptNewGrants,
            chargeGeneration = chargeGeneration,
            version = version,
            createdAt = createdAt,
            updatedAt = updatedAt,
            pastDueEndsAt = pastDueEndsAt,
            // 롤링 배포 중 이 열을 모르는 옛 작업자가 상태만 바꾼 행에는 낡은 예약이 남을 수 있다. 미납이 아니면 읽지 않는다
            autoRetryAt = autoRetryAt?.takeIf { status == SubscriptionStatus.PAST_DUE },
            autoRetries = autoRetries,
        )
    }

    companion object {
        fun from(model: Subscription): SubscriptionEntity =
            SubscriptionEntity(model.workspaceId, model.workspaceNameSnapshot).apply { reflect(model) }
    }
}
