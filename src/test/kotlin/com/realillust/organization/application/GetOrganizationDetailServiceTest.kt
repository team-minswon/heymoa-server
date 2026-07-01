package com.realillust.organization.application

import com.realillust.organization.application.dto.OrganizationDetailResult
import com.realillust.organization.application.exception.OrganizationNotFoundException
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationEntitlement
import com.realillust.organization.domain.OrganizationMember
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

class GetOrganizationDetailServiceTest :
    DescribeSpec({
        describe("조직 상세 조회") {
            it("멤버이면 조직 상세 정보를 반환한다") {
                val memberRepository = mockk<OrganizationMemberRepository>()
                val entitlementRepository = mockk<OrganizationEntitlementRepository>()
                val accessHandler = mockk<OrganizationAccessHandler>()
                val service = GetOrganizationDetailService(memberRepository, entitlementRepository, accessHandler)

                val organization = Organization(publicId = "org_abc123", name = "Test Org")
                val member =
                    OrganizationMember(organizationId = organization.id, userId = 1L, role = OrganizationRole.OWNER)
                val entitlement = OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE)

                every { accessHandler.findOrganizationAndMembership(1L, "org_abc123") } returns (organization to member)
                every { entitlementRepository.findByOrganizationId(organization.id) } returns entitlement
                every { memberRepository.countByOrganizationId(organization.id) } returns 3L

                val result = service(1L, "org_abc123")

                result.publicId shouldBe "org_abc123"
                result.name shouldBe "Test Org"
                result.role shouldBe OrganizationRole.OWNER
                result.planCode shouldBe PlanCode.FREE
                result.memberCount shouldBe 3L
            }

            it("멤버가 아니면 OrganizationNotFoundException을 던진다") {
                val memberRepository = mockk<OrganizationMemberRepository>()
                val entitlementRepository = mockk<OrganizationEntitlementRepository>()
                val accessHandler = mockk<OrganizationAccessHandler>()
                val service = GetOrganizationDetailService(memberRepository, entitlementRepository, accessHandler)

                every { accessHandler.findOrganizationAndMembership(99L, "org_abc123") } throws
                    OrganizationNotFoundException()

                shouldThrow<OrganizationNotFoundException> {
                    service(99L, "org_abc123")
                }
            }

            it("Entitlement가 없으면 OrganizationNotFoundException을 던진다") {
                val memberRepository = mockk<OrganizationMemberRepository>()
                val entitlementRepository = mockk<OrganizationEntitlementRepository>()
                val accessHandler = mockk<OrganizationAccessHandler>()
                val service = GetOrganizationDetailService(memberRepository, entitlementRepository, accessHandler)

                val organization = Organization(publicId = "org_noplan", name = "No Plan Org")
                val member =
                    OrganizationMember(organizationId = organization.id, userId = 1L, role = OrganizationRole.OWNER)

                every { accessHandler.findOrganizationAndMembership(1L, "org_noplan") } returns (organization to member)
                every { entitlementRepository.findByOrganizationId(organization.id) } returns null

                shouldThrow<OrganizationNotFoundException> {
                    service(1L, "org_noplan")
                }
            }
        }
    })
