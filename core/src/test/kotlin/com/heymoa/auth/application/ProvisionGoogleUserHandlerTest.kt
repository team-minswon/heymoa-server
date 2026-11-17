package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.shared.application.event.WorkspaceCreatedEvent
import com.heymoa.user.application.UserRepository
import com.heymoa.user.application.UserWriteHandler
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.application.WorkspaceWriteHandler
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.springframework.context.ApplicationEventPublisher

class ProvisionGoogleUserHandlerTest :
    DescribeSpec({
        describe("Google 신규 사용자를 프로비저닝하면") {
            val workspaceRepository = mockk<WorkspaceRepository>()
            val userRepository = mockk<UserRepository>()
            val workspaceMemberRepository = mockk<WorkspaceMemberRepository>()
            val eventPublisher = mockk<ApplicationEventPublisher>(relaxed = true)
            val handler =
                ProvisionGoogleUserHandler(
                    WorkspaceWriteHandler(workspaceRepository, workspaceMemberRepository, mockk(), mockk()),
                    UserWriteHandler(userRepository, mockk()),
                    eventPublisher,
                )
            val command = OAuth2LoginCommand(
                provider = AccountProvider.GOOGLE,
                providerAccountId = "google-account-id",
                email = "hong@example.com",
                name = "홍길동",
                image = null,
                ipAddress = null,
                userAgent = null,
            )
            val workspaceSlot = slot<Workspace>()
            val userSlot = slot<User>()
            val memberSlot = slot<WorkspaceMember>()
            val savedWorkspace = mockk<Workspace> { every { id } returns "01WORKSPACE01" }
            val savedUser = mockk<User> { every { id } returns "01USER0000001" }
            every { workspaceRepository.save(capture(workspaceSlot)) } returns savedWorkspace
            every { userRepository.save(capture(userSlot)) } returns savedUser
            every { workspaceMemberRepository.save(capture(memberSlot)) } answers { firstArg() }

            val result = handler(command)

            it("기본 워크스페이스와 ADMIN 멤버십을 만든다") {
                result shouldBe savedUser
                workspaceSlot.captured.name shouldBe "홍길동's 워크스페이스"
                workspaceSlot.captured.description.shouldBeNull()
                memberSlot.captured.workspaceId shouldBe "01WORKSPACE01"
                memberSlot.captured.userId shouldBe "01USER0000001"
                memberSlot.captured.role shouldBe WorkspaceMemberRole.ADMIN
            }

            it("기본 프로젝트를 만들도록 워크스페이스 생성 이벤트를 낸다") {
                verify(exactly = 1) { eventPublisher.publishEvent(WorkspaceCreatedEvent("01WORKSPACE01")) }
            }
        }
    })
