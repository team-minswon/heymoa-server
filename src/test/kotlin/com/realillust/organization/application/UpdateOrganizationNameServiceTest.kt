package com.realillust.organization.application

import com.realillust.organization.application.exception.OrganizationForbiddenException
import com.realillust.organization.application.exception.OrganizationNotFoundException
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationEntitlement
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot

class UpdateOrganizationNameServiceTest :
    DescribeSpec({
        describe("조직 이름 변경") {
            it("소유자이면 이름을 변경하고 저장한다") {
                val organizationRepository = mockk<OrganizationRepository>()
                val memberRepository = mockk<OrganizationMemberRepository>()
                val entitlementRepository = mockk<OrganizationEntitlementRepository>()
                val accessHandler = mockk<OrganizationAccessHandler>()
                val service = UpdateOrganizationNameService(
                    organizationRepository,
                    memberRepository,
                    entitlementRepository,
                    accessHandler,
                )

                val organization = Organization(publicId = "org_abc123", name = "Old Name")
                val entitlement = OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE)

                every { accessHandler.requireOwner(1L, "org_abc123") } returns organization
                val savedSlot = slot<Organization>()
                every { organizationRepository.save(capture(savedSlot)) } answers { savedSlot.captured }
                every { entitlementRepository.findByOrganizationId(organization.id) } returns entitlement
                every { memberRepository.countByOrganizationId(organization.id) } returns 1L

                val result = service(1L, "org_abc123", "New Name")

                result.name shouldBe "New Name"
                result.publicId shouldBe "org_abc123"
                result.role shouldBe OrganizationRole.OWNER
                result.planCode shouldBe PlanCode.FREE
                savedSlot.captured.name shouldBe "New Name"
            }

            it("소유자가 아니면 OrganizationForbiddenException을 던진다") {
                val organizationRepository = mockk<OrganizationRepository>()
                val memberRepository = mockk<OrganizationMemberRepository>()
                val entitlementRepository = mockk<OrganizationEntitlementRepository>()
                val accessHandler = mockk<OrganizationAccessHandler>()
                val service = UpdateOrganizationNameService(
                    organizationRepository,
                    memberRepository,
                    entitlementRepository,
                    accessHandler,
                )

                every { accessHandler.requireOwner(2L, "org_abc123") } throws OrganizationForbiddenException()

                shouldThrow<OrganizationForbiddenException> {
                    service(2L, "org_abc123", "New Name")
                }
            }

            it("저장 후 Entitlement가 없으면 OrganizationNotFoundException을 던진다") {
                val organizationRepository = mockk<OrganizationRepository>()
                val memberRepository = mockk<OrganizationMemberRepository>()
                val entitlementRepository = mockk<OrganizationEntitlementRepository>()
                val accessHandler = mockk<OrganizationAccessHandler>()
                val service = UpdateOrganizationNameService(
                    organizationRepository,
                    memberRepository,
                    entitlementRepository,
                    accessHandler,
                )

                val organization = Organization(publicId = "org_noplan", name = "Org")
                every { accessHandler.requireOwner(1L, "org_noplan") } returns organization
                val savedSlot = slot<Organization>()
                every { organizationRepository.save(capture(savedSlot)) } answers { savedSlot.captured }
                every { entitlementRepository.findByOrganizationId(organization.id) } returns null

                shouldThrow<OrganizationNotFoundException> {
                    service(1L, "org_noplan", "New Name")
                }
            }
        }
    })
