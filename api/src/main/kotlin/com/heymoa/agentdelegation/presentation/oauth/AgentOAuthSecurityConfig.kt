package com.heymoa.agentdelegation.presentation.oauth

import com.heymoa.agentdelegation.application.AgentOAuthRefreshHandler
import com.heymoa.agentdelegation.application.AgentOAuthRegistrationLimitHandler
import com.heymoa.agentdelegation.application.AgentOAuthStorageRepository
import com.heymoa.agentdelegation.application.AgentTokenCodec
import com.heymoa.agentdelegation.domain.AgentOAuthScopes
import com.heymoa.agentdelegation.infra.oauth.AgentOAuthEndpoints
import com.heymoa.agentdelegation.infra.oauth.AgentOAuthTokenGenerator
import com.heymoa.agentdelegation.infra.oauth.DigestOAuth2AuthorizationStore
import com.heymoa.common.presentation.api.security.AppResponseWriter
import com.heymoa.common.presentation.api.security.CookieBearerTokenResolver
import com.heymoa.shared.infra.AgentOAuthProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationEndpointConfigurer
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2ClientAuthenticationConfigurer
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2ClientRegistrationEndpointConfigurer
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2TokenEndpointConfigurer
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.ClientAuthenticationMethod
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationServerMetadataClaimNames
import org.springframework.security.oauth2.server.authorization.OAuth2ClientRegistration
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeAuthenticationProvider
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationContext
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationProvider
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationToken
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationValidator
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientRegistrationAuthenticationContext
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientRegistrationAuthenticationProvider
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientRegistrationAuthenticationToken
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientRegistrationAuthenticationValidator
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2RefreshTokenAuthenticationProvider
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.converter.OAuth2ClientRegistrationRegisteredClientConverter
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2AuthorizationCodeAuthenticationConverter
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2AuthorizationCodeRequestAuthenticationConverter
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2RefreshTokenAuthenticationConverter
import org.springframework.security.oauth2.server.resource.web.OAuth2ProtectedResourceMetadataFilter
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.AuthenticationConverter
import org.springframework.security.web.authentication.HttpStatusEntryPoint
import org.springframework.security.web.authentication.preauth.AbstractPreAuthenticatedProcessingFilter
import org.springframework.security.web.savedrequest.NullRequestCache
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
import org.springframework.security.web.util.matcher.OrRequestMatcher
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.util.function.Consumer

@Configuration
class AgentOAuthSecurityConfig(
    private val endpoints: AgentOAuthEndpoints,
    private val properties: AgentOAuthProperties,
    private val jwtDecoder: JwtDecoder,
    private val cookieBearerTokenResolver: CookieBearerTokenResolver,
    private val responseWriter: AppResponseWriter,
    private val registrationLimitHandler: AgentOAuthRegistrationLimitHandler,
    private val tokenCodec: AgentTokenCodec,
    private val authorizationStore: DigestOAuth2AuthorizationStore,
    private val storageRepository: AgentOAuthStorageRepository,
    private val registeredClients: RegisteredClientRepository,
    private val refreshHandler: AgentOAuthRefreshHandler,
    private val transactionManager: PlatformTransactionManager,
    private val clock: Clock,
) {
    @Bean
    @Order(3)
    fun agentOAuthSecurityFilterChain(http: HttpSecurity): SecurityFilterChain {
        val authorizationServer = OAuth2AuthorizationServerConfigurer()
        val resourceChecks = AgentOAuthResourceChecks(endpoints.resource)
        val resourceMetadata = PathPatternRequestMatcher.withDefaults()
            .matcher("${AgentOAuthEndpoints.RESOURCE_METADATA_PATH}/**")
        val authorize = PathPatternRequestMatcher.withDefaults()
            .matcher(HttpMethod.GET, AgentOAuthClosedEndpointsFilter.AUTHORIZE_PATH)

        http
            .securityMatcher(OrRequestMatcher(authorizationServer.endpointsMatcher, resourceMetadata))
            .with(authorizationServer) { server ->
                server.authorizationEndpoint { authorizationEndpoint(it, resourceChecks) }
                server.clientRegistrationEndpoint(::clientRegistrationEndpoint)
                server.tokenGenerator(AgentOAuthTokenGenerator(tokenCodec, properties, clock))
                server.clientAuthentication(::clientAuthentication)
                server.tokenEndpoint { tokenEndpoint(it, resourceChecks) }
                server.authorizationServerMetadataEndpoint { endpoint ->
                    endpoint.authorizationServerMetadataCustomizer { metadata -> metadata.claims(::trimMetadata) }
                }
            }
            .authorizeHttpRequests {
                it.requestMatchers(resourceMetadata).permitAll()
                it.requestMatchers(HttpMethod.POST, AgentOAuthRegistrationLimitFilter.REGISTER_PATH).permitAll()
                it.anyRequest().authenticated()
            }
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .requestCache { it.requestCache(NullRequestCache()) }
            .addFilterBefore(
                AgentOAuthClosedEndpointsFilter(responseWriter),
                AbstractPreAuthenticatedProcessingFilter::class.java,
            )
            .addFilterBefore(
                AgentOAuthRegistrationLimitFilter(registrationLimitHandler, responseWriter, clock),
                AbstractPreAuthenticatedProcessingFilter::class.java,
            )
            .addFilterBefore(
                AgentOAuthCookieAuthenticationFilter(jwtDecoder, cookieBearerTokenResolver),
                AbstractPreAuthenticatedProcessingFilter::class.java,
            )
            .addFilterBefore(protectedResourceMetadataFilter(), AbstractPreAuthenticatedProcessingFilter::class.java)
            .exceptionHandling {
                it.defaultAuthenticationEntryPointFor(webAuthorizeEntryPoint(), authorize)
                it.defaultAuthenticationEntryPointFor(HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED), { true })
            }
        return http.build()
    }

    private fun authorizationEndpoint(
        endpoint: OAuth2AuthorizationEndpointConfigurer,
        resourceChecks: AgentOAuthResourceChecks,
    ) {
        endpoint.consentPage(endpoints.webConsent)
        endpoint.errorResponseHandler(AgentOAuthAuthorizationErrorHandler())
        endpoint.authorizationRequestConverters { converters ->
            converters.replaceAll {
                if (it is OAuth2AuthorizationCodeRequestAuthenticationConverter) defaultScope(it) else it
            }
        }
        endpoint.authenticationProviders { providers ->
            providers.filterIsInstance<OAuth2AuthorizationCodeRequestAuthenticationProvider>().forEach {
                it.setAuthenticationValidator(
                    REDIRECT_URI_VALIDATOR.andThen(
                        SCOPE_VALIDATOR,
                    ).andThen(resourceChecks.authorizationRequest),
                )
                it.setAuthorizationConsentRequired { true }
            }
        }
    }

    private fun clientRegistrationEndpoint(endpoint: OAuth2ClientRegistrationEndpointConfigurer) {
        endpoint.openRegistrationAllowed(true)
        endpoint.authenticationProviders { providers ->
            providers.filterIsInstance<OAuth2ClientRegistrationAuthenticationProvider>().forEach {
                it.setAuthenticationValidator(registrationValidator())
                it.setRegisteredClientConverter(::toRegisteredClient)
            }
        }
    }

    // 공개 클라이언트의 갱신 요청(client_id 만)을 받습니다. SAS 는 code_verifier 가 있을 때만 받습니다
    private fun clientAuthentication(clientAuthentication: OAuth2ClientAuthenticationConfigurer) {
        clientAuthentication.authenticationConverter(PublicClientRefreshAuthenticationConverter())
        clientAuthentication.authenticationProvider(PublicClientRefreshAuthenticationProvider(registeredClients))
    }

    private fun tokenEndpoint(endpoint: OAuth2TokenEndpointConfigurer, resourceChecks: AgentOAuthResourceChecks) {
        val tokenEndpointHandler = AgentOAuthTokenEndpointHandler(authorizationStore, registeredClients)
        endpoint.accessTokenRequestConverters { converters ->
            // 코드 교환과 갱신 모두 resource 를 봅니다. SAS 는 둘 다 검사하지 않습니다
            converters.replaceAll {
                when (it) {
                    is OAuth2AuthorizationCodeAuthenticationConverter,
                    is OAuth2RefreshTokenAuthenticationConverter,
                    -> resourceChecks.tokenRequest(it)

                    else -> it
                }
            }
        }
        endpoint.authenticationProviders { providers ->
            val transactionTemplate = TransactionTemplate(transactionManager)
            providers.replaceAll {
                when (it) {
                    is OAuth2AuthorizationCodeAuthenticationProvider -> SerializedAuthorizationCodeProvider(
                        it,
                        authorizationStore,
                        storageRepository,
                        transactionTemplate,
                    )

                    is OAuth2RefreshTokenAuthenticationProvider -> SerializedRefreshTokenProvider(
                        it,
                        authorizationStore,
                        storageRepository,
                        refreshHandler,
                        transactionTemplate,
                        clock,
                    )

                    else -> it
                }
            }
        }
        endpoint.accessTokenResponseHandler(tokenEndpointHandler)
        endpoint.errorResponseHandler(tokenEndpointHandler)
    }

    /** SAS 기본 scope 검증기는 공개 등록에서 scope 를 전부 거절해 scope 를 넣어 등록하는 Codex 가 못 붙습니다. 쓰지 않습니다. */
    private fun registrationValidator(): Consumer<OAuth2ClientRegistrationAuthenticationContext> =
        OAuth2ClientRegistrationAuthenticationValidator.DEFAULT_REDIRECT_URI_VALIDATOR
            .andThen(OAuth2ClientRegistrationAuthenticationValidator.DEFAULT_JWK_SET_URI_VALIDATOR)
            .andThen { context ->
                val registration = context
                    .getAuthentication<OAuth2ClientRegistrationAuthenticationToken>()
                    .clientRegistration
                val redirectUris = registration.redirectUris.orEmpty()
                if (!AgentOAuthClientRules.fitsStorage(registration.clientName, redirectUris)) {
                    throw registrationError("invalid_client_metadata", "client_name·redirect_uris 길이")
                }
                if (redirectUris.isEmpty() ||
                    redirectUris.any { !AgentOAuthClientRules.isRegistrable(it, properties.allowedRedirectHosts) }
                ) {
                    throw registrationError("invalid_redirect_uri", "redirect_uris")
                }
                if (!AgentOAuthClientRules.isRegistrableScope(
                        registration.scopes.orEmpty(),
                        AgentOAuthScopes.ALL,
                    )
                ) {
                    throw registrationError("invalid_client_metadata", "scope")
                }
                if (!AgentOAuthClientRules.isRegistrableGrantTypes(registration.grantTypes.orEmpty())) {
                    throw registrationError("invalid_client_metadata", "grant_types")
                }
                // jwks_uri 를 받으면 길이 제한 없이 client_settings 에 실려 저장에서 터집니다
                if (registration.jwkSetUrl != null ||
                    !AgentOAuthClientRules.isRegistrableAuthMethod(registration.tokenEndpointAuthenticationMethod)
                ) {
                    throw registrationError("invalid_client_metadata", "token_endpoint_auth_method·jwks_uri")
                }
            }

    /**
     * scope 가 없으면 `mcp:read`·`mcp:write` 로 채웁니다. SAS 는 빈 scope 를 그대로 저장하고 동의 화면에 넘깁니다. 쓰기만 요청하면
     * 읽기를 더합니다. 허락할 범위가 요청의 부분집합이 아니면 SAS 가 동의를 거절합니다.
     */
    private fun defaultScope(delegate: AuthenticationConverter) = AuthenticationConverter { request ->
        val converted = delegate.convert(request)
        if (converted is OAuth2AuthorizationCodeRequestAuthenticationToken &&
            AgentOAuthScopes.READ !in converted.scopes
        ) {
            OAuth2AuthorizationCodeRequestAuthenticationToken(
                converted.authorizationUri,
                converted.clientId,
                converted.principal as Authentication,
                converted.redirectUri,
                converted.state,
                if (converted.scopes.isEmpty()) AgentOAuthScopes.ALL else converted.scopes + AgentOAuthScopes.READ,
                converted.additionalParameters,
            )
        } else {
            converted
        }
    }

    private fun toRegisteredClient(registration: OAuth2ClientRegistration): RegisteredClient {
        val base = requireNotNull(REGISTRATION_CONVERTER.convert(registration))
        return RegisteredClient.from(base)
            .scopes {
                it.clear()
                it.addAll(AgentOAuthScopes.ALL)
            }
            .clientSettings(
                ClientSettings.withSettings(base.clientSettings.settings)
                    .requireProofKey(true)
                    .requireAuthorizationConsent(true)
                    .build(),
            )
            .build()
    }

    private fun registrationError(code: String, field: String) = OAuth2AuthenticationException(
        OAuth2Error(code, "외부 에이전트 클라이언트 등록 거절: $field", RFC7591_ERROR_URI),
    )

    private fun webAuthorizeEntryPoint() = AuthenticationEntryPoint { request, response, _ ->
        val query = request.queryString?.let { "?$it" }.orEmpty()
        response.sendRedirect(endpoints.webAuthorize + query)
    }

    /** 기본값은 요청 주소로 `resource` 를 만들고 `authorization_servers` 를 비웁니다. MCP 사양이 둘 다 요구해 설정 주소로 채웁니다. */
    private fun protectedResourceMetadataFilter() = OAuth2ProtectedResourceMetadataFilter().apply {
        setProtectedResourceMetadataCustomizer { metadata ->
            metadata.resource(endpoints.resource)
                .authorizationServer(endpoints.issuer)
                .scope(AgentOAuthScopes.READ)
                .scope(AgentOAuthScopes.WRITE)
                .resourceName("HeyMoa")
                .tlsClientCertificateBoundAccessTokens(false)
        }
    }

    private companion object {
        val REGISTRATION_CONVERTER = OAuth2ClientRegistrationRegisteredClientConverter()
        const val RFC7591_ERROR_URI = "https://datatracker.ietf.org/doc/html/rfc7591#section-3.2.2"

        val REDIRECT_URI_VALIDATOR = Consumer<OAuth2AuthorizationCodeRequestAuthenticationContext> { context ->
            val requested = context.getAuthentication<OAuth2AuthorizationCodeRequestAuthenticationToken>().redirectUri
            val registered = context.registeredClient.redirectUris
            if (requested == null || !AgentOAuthClientRules.matchesRegistered(requested, registered)) {
                OAuth2AuthorizationCodeRequestAuthenticationValidator.DEFAULT_REDIRECT_URI_VALIDATOR.accept(context)
            }
        }

        val SCOPE_VALIDATOR = OAuth2AuthorizationCodeRequestAuthenticationValidator.DEFAULT_SCOPE_VALIDATOR

        fun trimMetadata(claims: MutableMap<String, Any>) {
            listOf(
                OAuth2AuthorizationServerMetadataClaimNames.INTROSPECTION_ENDPOINT,
                OAuth2AuthorizationServerMetadataClaimNames.INTROSPECTION_ENDPOINT_AUTH_METHODS_SUPPORTED,
                OAuth2AuthorizationServerMetadataClaimNames.REVOCATION_ENDPOINT,
                OAuth2AuthorizationServerMetadataClaimNames.REVOCATION_ENDPOINT_AUTH_METHODS_SUPPORTED,
                OAuth2AuthorizationServerMetadataClaimNames.JWKS_URI,
                "device_authorization_endpoint",
                "tls_client_certificate_bound_access_tokens",
                "dpop_signing_alg_values_supported",
            ).forEach(claims::remove)
            claims[OAuth2AuthorizationServerMetadataClaimNames.GRANT_TYPES_SUPPORTED] = listOf(
                AuthorizationGrantType.AUTHORIZATION_CODE.value,
                AuthorizationGrantType.REFRESH_TOKEN.value,
            )
            claims[OAuth2AuthorizationServerMetadataClaimNames.TOKEN_ENDPOINT_AUTH_METHODS_SUPPORTED] = listOf(
                ClientAuthenticationMethod.NONE.value,
                ClientAuthenticationMethod.CLIENT_SECRET_BASIC.value,
                ClientAuthenticationMethod.CLIENT_SECRET_POST.value,
            )
        }
    }
}
