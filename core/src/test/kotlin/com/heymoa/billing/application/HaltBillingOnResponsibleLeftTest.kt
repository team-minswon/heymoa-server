package com.heymoa.billing.application

import com.heymoa.workspace.application.event.WorkspaceMemberRoleChangedEvent
import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Clock

/**
 * 결제를 한 번도 쓰지 않은 공간(운영 기본)에서 멤버 나가기·추방·탈퇴·공간 삭제·강등은 root 를 한 번 찾아볼 뿐 결제 표에 쓰지 않는다.
 * 집행 목록으로 거르지 않는 까닭: 목록에서 빠진 공간에도 이미 보낸 승인이 남을 수 있어 청구 중단은 늘 해야 한다.
 */
class HaltBillingOnResponsibleLeftTest :
    DescribeSpec({
        val subscriptions = mockk<SubscriptionRepository> { every { findByWorkspaceIdForUpdate("W") } returns null }
        val methods = mockk<PaymentMethodRepository>()
        val setups = mockk<SetupRepository>()
        val keyDeletion = mockk<BillingKeyDeletionHandler>()
        val clock = Clock.systemUTC()
        val handler =
            HaltBillingOnResponsibleLeft(subscriptions, methods, setups, keyDeletion, mockk(), mockk(), mockk(), clock)

        it("root 가 없으면 이탈·삭제마다 root 조회 하나로 끝나고 아무것도 쓰지 않는다") {
            WorkspaceMembershipEndedEvent.Cause.entries.forEach {
                handler.on(WorkspaceMembershipEndedEvent("W", "U", it))
            }
            handler.on(WorkspaceMemberRoleChangedEvent("W", "U", WorkspaceMemberRole.ADMIN, WorkspaceMemberRole.MEMBER))

            verify(exactly = WorkspaceMembershipEndedEvent.Cause.entries.size + 1) {
                subscriptions.findByWorkspaceIdForUpdate("W")
            }
            confirmVerified(subscriptions, methods, setups, keyDeletion)
        }

        it("ADMIN 에서 내려가는 강등이 아니면 조회도 하지 않는다") {
            val untouched = mockk<SubscriptionRepository>()
            val h =
                HaltBillingOnResponsibleLeft(untouched, methods, setups, keyDeletion, mockk(), mockk(), mockk(), clock)
            h.on(WorkspaceMemberRoleChangedEvent("W", "U", WorkspaceMemberRole.MEMBER, WorkspaceMemberRole.ADMIN))

            confirmVerified(untouched, methods, setups, keyDeletion)
        }
    })
