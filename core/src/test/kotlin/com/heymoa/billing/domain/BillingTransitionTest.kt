package com.heymoa.billing.domain

import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import java.time.Instant

class BillingTransitionTest :
    DescribeSpec({
        val now = Instant.parse("2026-11-11T00:00:00Z")
        val scope = ProviderScope(BillingProvider.FAKE, BillingMode.TEST, "heymoa-fake")
        val plan =
            PlanSnapshot("PRO", "TEST_MONTHLY_V1", 9_900, "KRW", null, "BILLING_TEST_V1", null)
        val contract = Contract.restore("0CONTRACT0001", "0ROOT00000001", scope, now)
        val cycle = Cycle.restore(
            "0CYCLE0000001", "0ROOT00000001", "0CONTRACT0001", 1, CycleKind.PURCHASE, CycleStatus.OPEN,
            null, null, plan, now,
        )
        val method = PaymentMethod.restore(
            "0METHOD000001", "0ROOT00000001", "0CONTRACT0001", scope, "0USER00000001", 1, "customer",
            byteArrayOf(1), byteArrayOf(2), "v1", MethodStatus.ACTIVE, "BILLING_TEST_V1", now, null, now,
        )

        fun attempt() = PaymentAttempt.prepare(cycle, method, 1, "order-1", "월 구독", 0, now)

        describe("승인 시도는") {
            it("효과 슬롯을 FAILED 만 비운다") {
                AttemptStatus.entries.filter { it.holdsEffectSlot } shouldContainExactlyInAnyOrder
                    listOf(
                        AttemptStatus.PENDING,
                        AttemptStatus.PROCESSING,
                        AttemptStatus.UNKNOWN,
                        AttemptStatus.SUCCEEDED,
                    )
            }

            it("집을 때마다 세대가 오르고 UNKNOWN 은 조회 claim 으로만 PROCESSING 이 된다") {
                val a = attempt()
                a.claim(now.plusSeconds(60))
                a.markUnknown(now.plusSeconds(120), "TIMEOUT")
                a.claim(now.plusSeconds(180))

                a.status shouldBe AttemptStatus.PROCESSING
                a.claimGeneration shouldBe 2
            }

            it("UNKNOWN 을 FAILED 로 바로 바꾸지 못한다") {
                val a = attempt().apply {
                    claim(now.plusSeconds(60))
                    markUnknown(now, null)
                }

                shouldThrow<IllegalStateException> { a.fail("MANUAL", now) }
                a.flagManualReview()
                a.status shouldBe AttemptStatus.UNKNOWN
            }

            it("승인 요청은 한 번만 기록하고 이미 보낸 시도는 다시 보내지 못한다") {
                val a = attempt().apply { claim(now.plusSeconds(60)) }
                a.recordDispatch(now)

                shouldThrow<IllegalStateException> { a.recordDispatch(now.plusSeconds(500)) }
                a.firstDispatchedAt shouldBe now
            }

            it("보내지 못했음은 전송 기록을 지우고 처음 예정 시각 그대로 PENDING 으로 되돌린다") {
                val a = attempt().apply {
                    claim(now.plusSeconds(60))
                    recordDispatch(now.plusSeconds(1))
                }

                a.returnUndispatched(now.plusSeconds(2))

                a.status shouldBe AttemptStatus.PENDING
                a.firstDispatchedAt shouldBe null
                a.leaseUntil shouldBe null
                a.nextAttemptAt shouldBe now
                shouldThrow<IllegalStateException> { a.returnUndispatched(now) }
            }

            it("성공은 PROCESSING 에서만 확정한다") {
                shouldThrow<IllegalStateException> { attempt().succeed("pay-1", now, now) }
            }
        }

        describe("카드 등록은") {
            fun setup() = Setup.create(
                contract,
                "0USER00000001",
                SetupPurpose.PURCHASE,
                byteArrayOf(9),
                "customer",
                now.plusSeconds(1800),
                0,
                plan,
            )

            it("시작 전에만 취소된다") {
                setup().apply { cancel("USER_CANCELED") }.status shouldBe SetupStatus.CANCELED
                val issuing = setup().apply {
                    authorize(byteArrayOf(1), byteArrayOf(2))
                    requestIssue("0CYCLE0000001", now)
                }

                issuing.status.closableBeforeStart shouldBe false
                shouldThrow<IllegalStateException> { issuing.expire() }
            }

            it("결과 불명은 만료로 닫지 않고 발급 확정이나 회복 불가로만 끝난다") {
                SetupStatus.ISSUE_UNKNOWN.canTransitionTo(SetupStatus.EXPIRED) shouldBe false
                SetupStatus.ISSUE_UNKNOWN.canTransitionTo(SetupStatus.ISSUED) shouldBe true
                SetupStatus.ISSUE_UNKNOWN.canTransitionTo(SetupStatus.ISSUE_UNRECOVERABLE) shouldBe true
            }

            it("회복 불가로 닫으면 authKey 암호문을 남기지 않는다") {
                val closed = setup().apply {
                    authorize(byteArrayOf(1), byteArrayOf(2))
                    requestIssue("0CYCLE0000001", now)
                    issueUnknown(now)
                    unrecoverable()
                }

                closed.status shouldBe SetupStatus.ISSUE_UNRECOVERABLE
                closed.authKeyCiphertext shouldBe null
            }

            it("진행 중 슬롯은 CREATED·AUTHORIZED·ISSUING·ISSUE_UNKNOWN 이다") {
                SetupStatus.entries.filter { it.inProgress } shouldContainExactlyInAnyOrder
                    listOf(SetupStatus.CREATED, SetupStatus.AUTHORIZED, SetupStatus.ISSUING, SetupStatus.ISSUE_UNKNOWN)
            }
        }

        describe("구독은") {
            it("FREE 에서 바로 끝나지 않고 ENDED 에서 새 구매로 다시 ACTIVE 가 된다") {
                SubscriptionStatus.FREE.canTransitionTo(SubscriptionStatus.ENDED) shouldBe false
                SubscriptionStatus.ENDED.canTransitionTo(SubscriptionStatus.ACTIVE) shouldBe true
            }

            it("청구 중단은 세대를 올리고 갱신을 멈추며 삭제면 새 권한도 막는다") {
                val left = Subscription.open("0WORKSPACE001", "팀").apply { haltCharges(denyNewGrants = false) }
                val deleted = Subscription.open("0WORKSPACE002", "팀").apply { haltCharges(denyNewGrants = true) }

                left.chargeGeneration shouldBe 1
                left.cancelAtPeriodEnd shouldBe true
                left.acceptNewGrants shouldBe true
                deleted.acceptNewGrants shouldBe false
            }
        }

        describe("cycle 은") {
            it("ABANDONED 뒤에 결제로 되살아나지 않는다") {
                CycleStatus.ABANDONED.canTransitionTo(CycleStatus.PAID) shouldBe false
                CycleStatus.PAID.canTransitionTo(CycleStatus.REFUNDED) shouldBe true
            }
        }

        describe("지급은") {
            it("[startsAt, endsAt) 안에서만 유효하고 회수되면 무효다") {
                val period = BillingPeriod(now, now.plusSeconds(100))
                val grant = EntitlementGrant.paid("0ROOT00000001", "0ATTEMPT00001", period, 60_000, "TEST_MONTHLY_V1")

                grant.isEffectiveAt(now) shouldBe true
                grant.isEffectiveAt(period.end) shouldBe false
                grant.revoke(now)
                grant.isEffectiveAt(now) shouldBe false
            }
        }

        describe("시험 결제 안내는") {
            it("TEST 는 청구 없음이고 LIVE 는 안내가 없다") {
                TestPaymentNotice.of(BillingMode.TEST) shouldBe TestPaymentNotice.SIMULATED_NO_CHARGE
                TestPaymentNotice.of(BillingMode.LIVE) shouldBe null
            }
        }
    })
