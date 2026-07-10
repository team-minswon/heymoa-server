package com.heymoa.analysis.infra.persistence

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.AnalysisQueryDao
import com.heymoa.analysis.application.AnalysisRepository
import com.heymoa.analysis.application.dto.AnalysisListFilter
import com.heymoa.analysis.domain.Analysis
import com.heymoa.analysis.domain.AnalysisSource
import com.heymoa.analysis.domain.AnalysisStatus
import com.heymoa.apikey.application.ApiKeyRepository
import com.heymoa.apikey.application.CreateApiKeyService
import com.heymoa.organization.application.OrganizationEntitlementRepository
import com.heymoa.organization.application.OrganizationMemberRepository
import com.heymoa.organization.application.OrganizationRepository
import com.heymoa.organization.domain.Organization
import com.heymoa.organization.domain.OrganizationEntitlement
import com.heymoa.organization.domain.OrganizationMember
import com.heymoa.organization.domain.OrganizationRole
import com.heymoa.organization.domain.PlanCode
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.*

class AnalysisQueryDaoTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val analysisRepository: AnalysisRepository,
    private val analysisQueryDao: AnalysisQueryDao,
    private val objectMapper: ObjectMapper,
) : AbstractIntegrationTest() {

    @Test
    fun `분석 목록은 id 역순으로 limit보다 하나 더 조회한다`() {
        val owner = createUser("analysis-query-order@example.com")
        val organization = createOrganization(owner, "org_analysisqueryorder")
        val apiKey = createApiKey(owner, organization)
        val first = saveAnalysis(organization.id, apiKey.id, AnalysisStatus.RECEIVED)
        val second = saveAnalysis(organization.id, apiKey.id, AnalysisStatus.QUEUED)
        val third = saveAnalysis(organization.id, apiKey.id, AnalysisStatus.SUCCEEDED)

        val items = analysisQueryDao.findAnalysisListItems(
            organizationId = organization.id,
            filter = AnalysisListFilter(),
            cursor = null,
            limitPlusOne = 3,
        )

        assertThat(items.map { it.analysisId }).containsExactly(third.publicId, second.publicId, first.publicId)
        assertThat(items).allSatisfy { item -> assertThat(item.cursorId).isGreaterThan(0) }
    }

    @Test
    fun `분석 목록은 cursor보다 작은 id만 조회한다`() {
        val owner = createUser("analysis-query-cursor@example.com")
        val organization = createOrganization(owner, "org_analysisquerycursor")
        val apiKey = createApiKey(owner, organization)
        val oldAnalysis = saveAnalysis(organization.id, apiKey.id, AnalysisStatus.RECEIVED)
        val cursorAnalysis = saveAnalysis(organization.id, apiKey.id, AnalysisStatus.QUEUED)
        saveAnalysis(organization.id, apiKey.id, AnalysisStatus.SUCCEEDED)

        val items = analysisQueryDao.findAnalysisListItems(
            organizationId = organization.id,
            filter = AnalysisListFilter(),
            cursor = cursorAnalysis.id,
            limitPlusOne = 10,
        )

        assertThat(items.map { it.analysisId }).containsExactly(oldAnalysis.publicId)
    }

    @Test
    fun `분석 목록은 상태와 API 키로 필터링한다`() {
        val owner = createUser("analysis-query-filter@example.com")
        val organization = createOrganization(owner, "org_analysisqueryfilter")
        val targetApiKey = createApiKey(owner, organization, "Target key")
        val otherApiKey = createApiKey(owner, organization, "Other key")
        val target = saveAnalysis(organization.id, targetApiKey.id, AnalysisStatus.SUCCEEDED)
        saveAnalysis(organization.id, targetApiKey.id, AnalysisStatus.FAILED)
        saveAnalysis(organization.id, otherApiKey.id, AnalysisStatus.SUCCEEDED)

        val items = analysisQueryDao.findAnalysisListItems(
            organizationId = organization.id,
            filter = AnalysisListFilter(status = AnalysisStatus.SUCCEEDED, apiKeyId = targetApiKey.id),
            cursor = null,
            limitPlusOne = 10,
        )

        assertThat(items.map { it.analysisId }).containsExactly(target.publicId)
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Analysis Query User", email = email, emailVerified = true, image = null),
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

    private fun createApiKey(user: User, organization: Organization, name: String = "Analysis key") =
        requireNotNull(apiKeyRepository.findByKeyId(createApiKeyService(user.id, organization.publicId, name).id))

    private fun saveAnalysis(organizationId: Long, apiKeyId: Long, status: AnalysisStatus): Analysis =
        analysisRepository.save(
            Analysis(
                publicId = UUID.randomUUID(),
                organizationId = organizationId,
                apiKeyId = apiKeyId,
                source = AnalysisSource.API,
                status = status,
                requestPayload = objectMapper.readTree("""{"input":{"kind":"untyped"}}"""),
            ),
        )
}
