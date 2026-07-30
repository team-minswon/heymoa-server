package com.heymoa.workspace.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class WorkspaceInvitationTest :
    DescribeSpec({
        fun pendingInvitation() = WorkspaceInvitation.create(
            workspaceId = "0HZXEC1MK6P2M",
            inviterUserId = "0HZXEC1MK6P2N",
            inviteeUserId = "0HZXEC1MK6P2P",
            role = WorkspaceMemberRole.MEMBER,
        )

        describe("초대를 생성하면") {
            it("PENDING 상태로 생성된다") {
                pendingInvitation().status shouldBe WorkspaceInvitationStatus.PENDING
            }
            it("자기 자신 초대는 생성할 수 없다") {
                shouldThrow<IllegalArgumentException> {
                    WorkspaceInvitation.create(
                        "0HZXEC1MK6P2M",
                        "0HZXEC1MK6P2N",
                        "0HZXEC1MK6P2N",
                        WorkspaceMemberRole.MEMBER,
                    )
                }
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
            it("터미널 상태에서는 어떤 전이도 불가하다") {
                listOf<Pair<(WorkspaceInvitation) -> Unit, (WorkspaceInvitation) -> Unit>>(
                    Pair({ it.accept() }, { it.decline() }),
                    Pair({ it.decline() }, { it.accept() }),
                    Pair({ it.cancel() }, { it.accept() }),
                ).forEach { (first, second) ->
                    val invitation = pendingInvitation()
                    first(invitation)
                    shouldThrow<IllegalStateException> { second(invitation) }
                }
            }
        }
    })
