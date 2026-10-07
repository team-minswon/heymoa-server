package com.heymoa.workspace.domain

import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant

class WorkspaceInvitationTest :
    DescribeSpec({
        val now = Instant.parse("2026-08-03T00:00:00Z")

        fun pendingInvitation(
            inviteeUserId: String? = "0HZXEC1MK6P2P",
            expiresAt: Instant = now.plus(Duration.ofDays(1)),
            inviteeEmail: String = "invitee@heymoa.app",
        ) = WorkspaceInvitation.create(
            workspaceId = "0HZXEC1MK6P2M",
            inviterUserId = "0HZXEC1MK6P2N",
            inviteeUserId = inviteeUserId,
            inviteeEmail = inviteeEmail,
            tokenDigest = "d".repeat(64),
            expiresAt = expiresAt,
            role = WorkspaceMemberRole.MEMBER,
        )

        describe("초대를 생성하면") {
            it("PENDING 상태로 생성된다") {
                pendingInvitation().status shouldBe WorkspaceInvitationStatus.PENDING
            }
            it("자기 자신 초대는 생성할 수 없다") {
                shouldThrow<IllegalArgumentException> {
                    WorkspaceInvitation.create(
                        workspaceId = "0HZXEC1MK6P2M",
                        inviterUserId = "0HZXEC1MK6P2N",
                        inviteeUserId = "0HZXEC1MK6P2N",
                        inviteeEmail = "self@heymoa.app",
                        tokenDigest = "d".repeat(64),
                        expiresAt = now.plus(Duration.ofDays(1)),
                        role = WorkspaceMemberRole.MEMBER,
                    )
                }
            }
            it("미가입자 초대는 invitee 없이 생성된다") {
                pendingInvitation(inviteeUserId = null).inviteeUserId shouldBe null
            }
            it("inviteeEmail은 양끝 공백을 지우고 소문자로 정규화된다") {
                pendingInvitation(inviteeEmail = "  Invitee@HeyMoa.App \n").inviteeEmail shouldBe "invitee@heymoa.app"
            }
        }

        describe("상태 전이") {
            it("PENDING에서 수락하면 ACCEPTED가 된다") {
                val invitation = pendingInvitation()
                invitation.accept()
                invitation.status shouldBe WorkspaceInvitationStatus.ACCEPTED
            }
            it("PENDING에서 거절하면 DECLINED가 된다") {
                val invitation = pendingInvitation()
                invitation.decline()
                invitation.status shouldBe WorkspaceInvitationStatus.DECLINED
            }
            it("PENDING에서 취소하면 CANCELED가 된다") {
                val invitation = pendingInvitation()
                invitation.cancel()
                invitation.status shouldBe WorkspaceInvitationStatus.CANCELED
            }
            it("PENDING에서 만료 처리하면 EXPIRED가 된다") {
                val invitation = pendingInvitation()
                invitation.expire()
                invitation.status shouldBe WorkspaceInvitationStatus.EXPIRED
            }
            it("터미널 상태에서는 어떤 전이도 불가하다") {
                listOf<Pair<(WorkspaceInvitation) -> Unit, (WorkspaceInvitation) -> Unit>>(
                    Pair({ it.accept() }, { it.decline() }),
                    Pair({ it.decline() }, { it.accept() }),
                    Pair({ it.cancel() }, { it.accept() }),
                    Pair({ it.expire() }, { it.accept() }),
                    Pair({ it.accept() }, { it.expire() }),
                ).forEach { (first, second) ->
                    val invitation = pendingInvitation()
                    first(invitation)
                    shouldThrow<IllegalStateException> { second(invitation) }
                }
            }
        }

        describe("만료 판정") {
            it("expiresAt이 지나면 만료다") {
                pendingInvitation(expiresAt = now).isExpired(now.plusSeconds(1)) shouldBe true
            }
            it("expiresAt 이전이면 만료가 아니다") {
                pendingInvitation(expiresAt = now).isExpired(now.minusSeconds(1)) shouldBe false
            }
            it("expiresAt 정각은 만료가 아니다") {
                pendingInvitation(expiresAt = now).isExpired(now) shouldBe false
            }
        }

        describe("requirePendingAt") {
            it("PENDING이고 만료 전이면 통과한다") {
                val invitation = pendingInvitation(expiresAt = now)
                invitation.requirePendingAt(now)
                invitation.status shouldBe WorkspaceInvitationStatus.PENDING
            }
            it("PENDING이고 만료됐으면 EXPIRED로 전이하고 만료 예외를 던진다") {
                val invitation = pendingInvitation(expiresAt = now)
                shouldThrow<InvitationExpiredException> { invitation.requirePendingAt(now.plusSeconds(1)) }
                invitation.status shouldBe WorkspaceInvitationStatus.EXPIRED
            }
            it("PENDING이 아니면 대기 중이 아니라는 예외를 던진다") {
                val invitation = pendingInvitation()
                invitation.accept()
                shouldThrow<InvitationNotPendingException> { invitation.requirePendingAt(now) }
            }
            it("이미 EXPIRED면 만료 예외가 아니라 대기 중이 아니라는 예외를 던진다") {
                val invitation = pendingInvitation(expiresAt = now)
                invitation.expire()
                shouldThrow<InvitationNotPendingException> { invitation.requirePendingAt(now.plusSeconds(1)) }
            }
        }

        describe("assignInvitee") {
            it("미가입자 초대에 사용자를 연결한다") {
                val invitation = pendingInvitation(inviteeUserId = null)
                invitation.assignInvitee("0HZXEC1MK6P2Q")
                invitation.inviteeUserId shouldBe "0HZXEC1MK6P2Q"
            }
            it("이미 사용자가 연결된 초대에는 재연결할 수 없다") {
                val invitation = pendingInvitation()
                shouldThrow<IllegalStateException> { invitation.assignInvitee("0HZXEC1MK6P2Q") }
            }
            it("PENDING이 아니면 연결할 수 없다") {
                val invitation = pendingInvitation(inviteeUserId = null)
                invitation.expire()
                shouldThrow<IllegalStateException> { invitation.assignInvitee("0HZXEC1MK6P2Q") }
            }
        }
    })
