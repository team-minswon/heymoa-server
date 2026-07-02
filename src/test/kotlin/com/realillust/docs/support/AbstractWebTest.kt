package com.realillust.docs.support

import com.fasterxml.jackson.databind.ObjectMapper
import com.ninjasquad.springmockk.MockkBean
import com.realillust.analysis.application.AnalysisReceiptService
import com.realillust.analysis.application.CaffeineRateLimiter
import com.realillust.analysis.application.GetAnalysesForOrganizationService
import com.realillust.analysis.application.GetAnalysisDetailService
import com.realillust.analysis.application.GetUsageSummaryService
import com.realillust.analysis.presentation.api.AnalysisV1Controller
import com.realillust.analysis.presentation.api.OrganizationAnalysisV1Controller
import com.realillust.analysis.presentation.api.OrganizationUsageV1Controller
import com.realillust.apikey.application.ApiKeyAuthenticator
import com.realillust.apikey.application.CreateApiKeyService
import com.realillust.apikey.application.GetApiKeysService
import com.realillust.apikey.application.RevokeApiKeyService
import com.realillust.apikey.application.UpdateApiKeyNameService
import com.realillust.apikey.presentation.api.ApiKeyV1Controller
import com.realillust.auth.application.LogoutSessionService
import com.realillust.auth.application.RefreshSessionTokensService
import com.realillust.auth.presentation.api.AuthCookieWriter
import com.realillust.auth.presentation.api.AuthV1Controller
import com.realillust.common.presentation.api.GlobalExceptionHandler
import com.realillust.common.presentation.api.security.SecurityErrorResponseWriter
import com.realillust.idempotency.application.IdempotencyCoordinator
import com.realillust.idempotency.presentation.api.IdempotencyRoutePolicy
import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.application.SubmitOnboardingProfileService
import com.realillust.onboarding.presentation.api.OnboardingV1Controller
import com.realillust.organization.application.GetOrganizationDetailService
import com.realillust.organization.application.GetOrganizationMembersService
import com.realillust.organization.application.GetOrganizationsForUserService
import com.realillust.organization.application.UpdateOrganizationNameService
import com.realillust.organization.presentation.api.OrganizationV1Controller
import com.realillust.user.application.GetCurrentUserService
import com.realillust.user.presentation.api.UserV1Controller
import com.realillust.webhook.application.CreateWebhookEndpointService
import com.realillust.webhook.application.DeleteWebhookEndpointService
import com.realillust.webhook.application.GetWebhookAttemptsService
import com.realillust.webhook.application.GetWebhookDeliveriesService
import com.realillust.webhook.application.GetWebhookEndpointsService
import com.realillust.webhook.application.UpdateWebhookEndpointService
import com.realillust.webhook.presentation.api.WebhookDeliveryV1Controller
import com.realillust.webhook.presentation.api.WebhookV1Controller
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.security.oauth2.client.servlet.OAuth2ClientWebSecurityAutoConfiguration
import org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.OAuth2ResourceServerAutoConfiguration
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestConstructor
import org.springframework.test.web.servlet.MockMvc
import org.springframework.web.context.WebApplicationContext

/**
 * WebMvc slice base for controller contract and documentation tests.
 *
 * Keep this class focused on web-layer wiring. Add controller dependencies here only when a docs test
 * needs that controller in the slice.
 */
@WebMvcTest(
    controllers = [
        AnalysisV1Controller::class,
        ApiKeyV1Controller::class,
        AuthV1Controller::class,
        OnboardingV1Controller::class,
        OrganizationAnalysisV1Controller::class,
        OrganizationUsageV1Controller::class,
        OrganizationV1Controller::class,
        UserV1Controller::class,
        WebhookDeliveryV1Controller::class,
        WebhookV1Controller::class,
    ],
    excludeAutoConfiguration = [
        OAuth2ClientWebSecurityAutoConfiguration::class,
        OAuth2ResourceServerAutoConfiguration::class,
    ],
)
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(GlobalExceptionHandler::class, DocsWebMvcTestConfig::class)
abstract class AbstractWebTest {

    @Autowired
    protected lateinit var webApplicationContext: WebApplicationContext

    @Autowired
    protected lateinit var mockMvc: MockMvc

    @Autowired
    protected lateinit var objectMapper: ObjectMapper

    @MockkBean
    protected lateinit var analysisReceiptService: AnalysisReceiptService

    @MockkBean
    protected lateinit var getAnalysisDetailService: GetAnalysisDetailService

    @MockkBean
    protected lateinit var getAnalysesForOrganizationService: GetAnalysesForOrganizationService

    @MockkBean
    protected lateinit var getUsageSummaryService: GetUsageSummaryService

    @MockkBean
    protected lateinit var getApiKeysService: GetApiKeysService

    @MockkBean
    protected lateinit var createApiKeyService: CreateApiKeyService

    @MockkBean
    protected lateinit var updateApiKeyNameService: UpdateApiKeyNameService

    @MockkBean
    protected lateinit var revokeApiKeyService: RevokeApiKeyService

    @MockkBean
    protected lateinit var refreshSessionTokensService: RefreshSessionTokensService

    @MockkBean
    protected lateinit var logoutSessionService: LogoutSessionService

    @MockkBean
    protected lateinit var authCookieWriter: AuthCookieWriter

    @MockkBean
    protected lateinit var submitOnboardingProfileService: SubmitOnboardingProfileService

    @MockkBean
    protected lateinit var getOrganizationDetailService: GetOrganizationDetailService

    @MockkBean
    protected lateinit var getOrganizationMembersService: GetOrganizationMembersService

    @MockkBean
    protected lateinit var getOrganizationsForUserService: GetOrganizationsForUserService

    @MockkBean
    protected lateinit var updateOrganizationNameService: UpdateOrganizationNameService

    @MockkBean
    protected lateinit var getCurrentUserService: GetCurrentUserService

    @MockkBean
    protected lateinit var createWebhookEndpointService: CreateWebhookEndpointService

    @MockkBean
    protected lateinit var getWebhookEndpointsService: GetWebhookEndpointsService

    @MockkBean
    protected lateinit var updateWebhookEndpointService: UpdateWebhookEndpointService

    @MockkBean
    protected lateinit var deleteWebhookEndpointService: DeleteWebhookEndpointService

    @MockkBean
    protected lateinit var getWebhookDeliveriesService: GetWebhookDeliveriesService

    @MockkBean
    protected lateinit var getWebhookAttemptsService: GetWebhookAttemptsService

    @MockkBean
    protected lateinit var caffeineRateLimiter: CaffeineRateLimiter

    @MockkBean
    protected lateinit var onboardingProfileRepository: OnboardingProfileRepository

    @MockkBean
    protected lateinit var apiKeyAuthenticator: ApiKeyAuthenticator

    @MockkBean
    protected lateinit var securityErrorResponseWriter: SecurityErrorResponseWriter

    @MockkBean
    protected lateinit var idempotencyRoutePolicy: IdempotencyRoutePolicy

    @MockkBean
    protected lateinit var idempotencyCoordinator: IdempotencyCoordinator
}
