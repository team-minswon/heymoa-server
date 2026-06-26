package com.realillust.apikey.infra.persistence

import com.realillust.apikey.application.ApiKeyQueryDao
import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.ApiKeyStatusFilter
import com.realillust.apikey.domain.ApiKey
import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.application.OrganizationMemberRepository
import com.realillust.organization.application.OrganizationRepository
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationEntitlement
import com.realillust.organization.domain.OrganizationMember
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ApiKeyQueryDaoTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyQueryDao: ApiKeyQueryDao,
) : AbstractIntegrationTest() {

    @Test
    fun `API key 목록은 creator 정보와 masked key를 포함한다`() {
        val owner = createUser("apikey-query-owner@example.com", "Query Owner")
        val organization = createOrganization(owner, "org_apikeyquery")
        apiKeyRepository.save(
            ApiKey(
                keyId = "key_query_active",
                organizationId = organization.id,
                name = "Active key",
                secretKeyHash = "query-active-hash",
                secretSuffix = "A1b2",
                createdByUserId = owner.id,
            ),
        )

        val items = apiKeyQueryDao.findItemsByOrganizationId(organization.id, ApiKeyStatusFilter.ACTIVE, 50)

        assertThat(items).hasSize(1)
        assertThat(items.single().id).isEqualTo("key_query_active")
        assertThat(items.single().maskedKey).isEqualTo("sk_live_...A1b2")
        assertThat(items.single().createdBy.name).isEqualTo("Query Owner")
    }

    @Test
    fun `status filter는 revoked key를 분리한다`() {
        val owner = createUser("apikey-query-revoked@example.com", "Query Revoked")
        val organization = createOrganization(owner, "org_apikeyqueryrevoked")
        apiKeyRepository.save(
            ApiKey(
                keyId = "key_query_active2",
                organizationId = organization.id,
                name = "Active",
                secretKeyHash = "query-active2-hash",
                secretSuffix = "C3d4",
                createdByUserId = owner.id,
            ),
        )
        val revoked = apiKeyRepository.save(
            ApiKey(
                keyId = "key_query_revoked",
                organizationId = organization.id,
                name = "Revoked",
                secretKeyHash = "query-revoked-hash",
                secretSuffix = "E5f6",
                createdByUserId = owner.id,
            ),
        )
        revoked.revoke()
        apiKeyRepository.save(revoked)

        assertThat(apiKeyQueryDao.findItemsByOrganizationId(organization.id, ApiKeyStatusFilter.ACTIVE, 50))
            .extracting("id")
            .containsExactly("key_query_active2")
        assertThat(apiKeyQueryDao.findItemsByOrganizationId(organization.id, ApiKeyStatusFilter.REVOKED, 50))
            .extracting("id")
            .containsExactly("key_query_revoked")
        assertThat(apiKeyQueryDao.findItemsByOrganizationId(organization.id, ApiKeyStatusFilter.ALL, 50))
            .extracting("id")
            .containsExactly("key_query_revoked", "key_query_active2")
    }

    private fun createUser(email: String, name: String): User = userRepository.save(
        User(name = name, email = email, emailVerified = true, image = null),
    )

    private fun createOrganization(user: User, publicId: String): Organization {
        val organization = organizationRepository.save(
            Organization(publicId = publicId, name = "$publicId organization"),
        )
        organizationMemberRepository.save(
            OrganizationMember(organizationId = organization.id, userId = user.id, role = OrganizationRole.OWNER),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE),
        )
        return organization
    }
}
