package com.realillust.inspection.presentation

import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.ApiKeyService
import com.realillust.inspection.application.InspectionRepository
import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.application.OrganizationMemberRepository
import com.realillust.organization.application.OrganizationRepository
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationEntitlement
import com.realillust.organization.domain.OrganizationMember
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractE2eTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import io.restassured.RestAssured
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus

class InspectionE2eTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
    private val inspectionRepository: InspectionRepository,
) : AbstractE2eTest() {

    @Test
    fun `active API key로 inspection receipt를 생성한다`() {
        val owner = createUser("inspection-e2e@example.com")
        val organization = createOrganization(owner, "org_inspectione2e")
        val createdKey = apiKeyService.create(owner.id, organization.publicId, "Inspection key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))

        val inspectionId = RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${createdKey.secretKey}")
            .body("""{"input":{"kind":"untyped","value":"sample"}}""")
            .post("/v1/inspections")
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())
            .body("success", equalTo(true))
            .body("data.inspectionId", startsWith("insp_"))
            .body("data.status", equalTo("RECEIVED"))
            .extract()
            .path<String>("data.inspectionId")

        val saved = inspectionRepository.findByPublicId(inspectionId)
        assertThat(saved).isNotNull
        assertThat(saved?.organizationId).isEqualTo(organization.id)
        assertThat(saved?.apiKeyId).isEqualTo(apiKey.id)
        assertThat(saved?.requestPayload?.get("input")?.get("value")?.asString()).isEqualTo("sample")
    }

    @Test
    fun `API key가 없으면 inspection receipt를 생성할 수 없다`() {
        RestAssured.given()
            .body("""{"input":{"kind":"untyped"}}""")
            .post("/v1/inspections")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("API_KEY_AUTHENTICATION_FAILED"))
    }

    @Test
    fun `유효하지 않은 API key는 inspection receipt를 생성할 수 없다`() {
        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer sk_live_invalid")
            .body("""{"input":{"kind":"untyped"}}""")
            .post("/v1/inspections")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("API_KEY_AUTHENTICATION_FAILED"))
    }

    @Test
    fun `폐기된 API key는 inspection receipt를 생성할 수 없다`() {
        val owner = createUser("inspection-revoked-e2e@example.com")
        val organization = createOrganization(owner, "org_inspectionrevokede2e")
        val createdKey = apiKeyService.create(owner.id, organization.publicId, "Revoked inspection key")
        apiKeyService.revoke(owner.id, organization.publicId, createdKey.id)

        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${createdKey.secretKey}")
            .body("""{"input":{"kind":"untyped"}}""")
            .post("/v1/inspections")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("API_KEY_AUTHENTICATION_FAILED"))
    }

    @Test
    fun `JSON object가 아니면 inspection receipt를 생성할 수 없다`() {
        val owner = createUser("inspection-invalid-e2e@example.com")
        val organization = createOrganization(owner, "org_inspectioninvalide2e")
        val createdKey = apiKeyService.create(owner.id, organization.publicId, "Inspection key")

        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${createdKey.secretKey}")
            .body("""["not-an-object"]""")
            .post("/v1/inspections")
            .then()
            .statusCode(HttpStatus.BAD_REQUEST.value())
            .body("success", equalTo(false))
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Inspection E2E User", email = email, emailVerified = true, image = null),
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
