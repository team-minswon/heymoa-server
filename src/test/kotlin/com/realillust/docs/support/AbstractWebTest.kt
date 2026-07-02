package com.realillust.docs.support

import com.ninjasquad.springmockk.MockkBean
import com.realillust.analysis.application.AnalysisReceiptService
import com.realillust.analysis.application.CaffeineRateLimiter
import com.realillust.analysis.application.GetAnalysisDetailService
import com.realillust.analysis.presentation.api.AnalysisV1Controller
import com.realillust.apikey.application.ApiKeyAuthenticator
import com.realillust.common.presentation.api.GlobalExceptionHandler
import com.realillust.common.presentation.api.security.SecurityErrorResponseWriter
import com.realillust.idempotency.application.IdempotencyCoordinator
import com.realillust.idempotency.presentation.api.IdempotencyRoutePolicy
import com.realillust.onboarding.application.OnboardingProfileRepository
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.OAuth2ResourceServerWebSecurityAutoConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestConstructor
import org.springframework.test.web.servlet.MockMvc
import org.springframework.web.context.WebApplicationContext
import tools.jackson.databind.ObjectMapper

/**
 * WebMvc slice base for controller contract and documentation tests.
 *
 * Keep this class focused on web-layer wiring. Add controller dependencies here only when a docs test
 * needs that controller in the slice.
 */
@WebMvcTest(
    controllers = [
        AnalysisV1Controller::class,
    ],
    excludeAutoConfiguration = [
        OAuth2ClientWebSecurityAutoConfiguration::class,
        OAuth2ResourceServerWebSecurityAutoConfiguration::class,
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
