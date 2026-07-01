package com.realillust.organization.application

import com.realillust.organization.application.dto.OrganizationSummaryResult
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

class GetOrganizationsForUserServiceTest :
    DescribeSpec({
        describe("내 조직 목록 조회") {
            it("사용자 ID로 소속 조직 목록을 반환한다") {
                val organizationDao = mockk<OrganizationDao>()
                val service = GetOrganizationsForUserService(organizationDao)

                val expectedResult = listOf(
                    OrganizationSummaryResult(
                        publicId = "org_abc123",
                        name = "My Organization",
                        role = OrganizationRole.OWNER,
                        planCode = PlanCode.FREE,
                    ),
                )
                every { organizationDao.findMyOrganizations(42L) } returns expectedResult

                val result = service(42L)

                result shouldBe expectedResult
                result.first().publicId shouldBe "org_abc123"
                result.first().role shouldBe OrganizationRole.OWNER
            }

            it("소속 조직이 없으면 빈 목록을 반환한다") {
                val organizationDao = mockk<OrganizationDao>()
                val service = GetOrganizationsForUserService(organizationDao)

                every { organizationDao.findMyOrganizations(99L) } returns emptyList()

                val result = service(99L)

                result shouldBe emptyList()
            }
        }
    })
