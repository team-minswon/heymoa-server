package com.heymoa.agentdelegation.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant

class AgentDelegationTest :
    DescribeSpec({
        val createdAt = Instant.parse("2026-10-01T00:00:00Z")

        fun delegation() = AgentDelegation.create(
            "0HZX2K7M9Q4AB",
            "0HZX2K7M9Q4AA",
            "노트북 Claude Code",
            createdAt,
            AgentCredentialKind.PERSONAL_TOKEN,
        )

        describe("만료는") {
            it("쓴 적이 없으면 만든 시각부터 90일째에 온다") {
                val delegation = delegation()

                delegation.status(createdAt.plus(Duration.ofDays(90)).minusSeconds(1)) shouldBe
                    AgentDelegationStatus.ACTIVE
                delegation.status(createdAt.plus(Duration.ofDays(90))) shouldBe AgentDelegationStatus.EXPIRED
            }

            it("쓸 때마다 마지막 사용부터 다시 90일로 밀린다") {
                val delegation = delegation()
                val usedAt = createdAt.plus(Duration.ofDays(80))

                delegation.touch(usedAt)

                delegation.lastUsedAt shouldBe usedAt
                delegation.status(createdAt.plus(Duration.ofDays(100))) shouldBe AgentDelegationStatus.ACTIVE
                delegation.status(usedAt.plus(Duration.ofDays(90))) shouldBe AgentDelegationStatus.EXPIRED
            }

            it("한 시간 안의 두 번째 사용은 기록하지 않는다") {
                val delegation = delegation()
                val first = createdAt.plus(Duration.ofDays(1))
                delegation.touch(first)

                delegation.touch(first.plus(Duration.ofMinutes(59)))
                delegation.lastUsedAt shouldBe first

                delegation.touch(first.plus(Duration.ofHours(1)))
                delegation.lastUsedAt shouldBe first.plus(Duration.ofHours(1))
            }
        }

        describe("회수하면") {
            it("만료 전이어도 회수됨이다") {
                val delegation = delegation()

                delegation.revoke(AgentDelegationRevokeReason.USER, createdAt.plusSeconds(10))

                delegation.status(createdAt.plusSeconds(11)) shouldBe AgentDelegationStatus.REVOKED
                delegation.isActive(createdAt.plusSeconds(11)) shouldBe false
            }

            it("다시 회수해도 처음 사유와 시각이 남는다") {
                val delegation = delegation()
                val firstAt = createdAt.plusSeconds(10)
                delegation.revoke(AgentDelegationRevokeReason.USER, firstAt)

                delegation.revoke(AgentDelegationRevokeReason.MEMBERSHIP_ENDED, createdAt.plusSeconds(20))

                delegation.revokeReason shouldBe AgentDelegationRevokeReason.USER
                delegation.revokedAt shouldBe firstAt
            }
        }
    })
