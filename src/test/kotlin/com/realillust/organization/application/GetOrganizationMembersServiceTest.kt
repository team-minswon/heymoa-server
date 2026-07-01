package com.realillust.organization.application

import com.realillust.organization.application.dto.OrganizationMemberResult
import com.realillust.organization.application.exception.OrganizationNotFoundException
import com.realillust.organization.domain.OrganizationRole
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import java.time.Instant

class GetOrganizationMembersServiceTest :
    DescribeSpec({
        describe("조직 멤버 목록 조회") {
            it("멤버이면 해당 조직의 멤버 목록을 반환한다") {
                val organizationDao = mockk<OrganizationDao>()
                val accessHandler = mockk<OrganizationAccessHandler>()
                val service = GetOrganizationMembersService(organizationDao, accessHandler)

                val expectedMembers = listOf(
                    OrganizationMemberResult(
                        userId = 1L,
                        name = "홍길동",
                        email = "gildong@example.com",
                        image = null,
                        role = OrganizationRole.OWNER,
                        joinedAt = Instant.now(),
                    ),
                )
                every { accessHandler.requireMember(1L, "org_abc123") } returns mockk()
                every { organizationDao.findMembersByOrganizationPublicId("org_abc123") } returns expectedMembers

                val result = service(1L, "org_abc123")

                result shouldBe expectedMembers
                result.first().name shouldBe "홍길동"
                result.first().role shouldBe OrganizationRole.OWNER
            }

            it("멤버가 아니면 OrganizationNotFoundException을 던진다") {
                val organizationDao = mockk<OrganizationDao>()
                val accessHandler = mockk<OrganizationAccessHandler>()
                val service = GetOrganizationMembersService(organizationDao, accessHandler)

                every { accessHandler.requireMember(99L, "org_abc123") } throws OrganizationNotFoundException()

                shouldThrow<OrganizationNotFoundException> {
                    service(99L, "org_abc123")
                }
            }
        }
    })
