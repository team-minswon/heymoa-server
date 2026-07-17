package com.heymoa.invitation.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant

class WorkspaceInvitationTest :
    DescribeSpec({
        val now = Instant.parse("2026-07-18T00:00:00Z")

        describe("워크스페이스 초대 생성") {
            it("이메일을 정규화하고 PENDING 초대를 만든다") {
                val invitation = invitation(now = now)

                invitation.inviteeEmail shouldBe "invitee@example.com"
                invitation.status shouldBe WorkspaceInvitationStatus.PENDING
                invitation.tokenVersion shouldBe 1
                invitation.expiresAt shouldBe now.plus(Duration.ofDays(7))
                invitation.resolvedAt.shouldBeNull()
            }

            it("초대 역할은 ADMIN 또는 MEMBER만 제공한다") {
                WorkspaceInvitationRole.entries shouldContainExactly
                    listOf(WorkspaceInvitationRole.ADMIN, WorkspaceInvitationRole.MEMBER)
            }
        }

        describe("워크스페이스 초대 상태 전이") {
            it("PENDING 초대를 수락하면 ACCEPTED와 해결 시각을 기록한다") {
                val invitation = invitation(now = now)
                val acceptedAt = now.plusSeconds(1)

                invitation.accept(acceptedAt)

                invitation.status shouldBe WorkspaceInvitationStatus.ACCEPTED
                invitation.resolvedAt shouldBe acceptedAt
            }

            it("PENDING 초대를 거절하거나 취소할 수 있다") {
                val rejected = invitation(now = now)
                val canceled = invitation(now = now)

                rejected.reject(now.plusSeconds(1))
                canceled.cancel(now.plusSeconds(2))

                rejected.status shouldBe WorkspaceInvitationStatus.REJECTED
                canceled.status shouldBe WorkspaceInvitationStatus.CANCELED
            }

            it("만료 시각부터 EXPIRED로 바꾼다") {
                val invitation = invitation(now = now, ttl = Duration.ofSeconds(1))

                invitation.expireIfNeeded(now.plusSeconds(1)) shouldBe true

                invitation.status shouldBe WorkspaceInvitationStatus.EXPIRED
                invitation.resolvedAt shouldBe now.plusSeconds(1)
            }

            it("종료된 초대는 다시 전이할 수 없다") {
                val invitation = invitation(now = now)
                invitation.accept(now.plusSeconds(1))

                shouldThrow<IllegalStateException> {
                    invitation.cancel(now.plusSeconds(2))
                }
            }
        }

        describe("워크스페이스 초대 재발송") {
            it("digest와 만료 시각을 교체하고 버전을 증가시킨다") {
                val invitation = invitation(now = now)
                val rotatedAt = now.plusSeconds(30)

                invitation.rotateToken("b".repeat(64), rotatedAt, Duration.ofDays(7))

                invitation.tokenDigest shouldBe "b".repeat(64)
                invitation.tokenVersion shouldBe 2
                invitation.expiresAt shouldBe rotatedAt.plus(Duration.ofDays(7))
                invitation.resolvedAt.shouldBeNull()
            }

            it("종료된 초대는 재발송할 수 없다") {
                val invitation = invitation(now = now)
                invitation.cancel(now.plusSeconds(1))

                shouldThrow<IllegalStateException> {
                    invitation.rotateToken("b".repeat(64), now.plusSeconds(2), Duration.ofDays(7))
                }
            }
        }
    }) {
    companion object {
        private fun invitation(now: Instant, ttl: Duration = Duration.ofDays(7)): WorkspaceInvitation =
            WorkspaceInvitation.create(
                workspaceId = "0HZX2K7M9Q4AB",
                inviterUserId = "0HZX2K7M9Q4AC",
                inviteeEmail = " Invitee@Example.COM ",
                role = WorkspaceInvitationRole.ADMIN,
                tokenDigest = "a".repeat(64),
                now = now,
                ttl = ttl,
            )
    }
}
