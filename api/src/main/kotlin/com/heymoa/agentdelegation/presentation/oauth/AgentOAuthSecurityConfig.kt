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
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer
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

/**
 * 외부 에이전트 OAuth 인가 서버 체인(APP-885). 순서는 `/mcp`(2) 다음, 경로를 가리지 않는 쿠키 체인(4) 앞이다.
 *
 * 메타데이터로 인가 서버를 찾고, 인가 요청에서 사람을 확인해 web 동의 화면으로 보낸다. 동의는 이 체인이 아니라 쿠키 체인의
 * 동의 API 가 받는다 — 동의 결과에 워크스페이스를 실어 위임과 묶어야 해서다(APP-886). SAS 의 동의 제출 엔드포인트는
 * [AgentOAuthClosedEndpointsFilter] 가 닫아 둔다.
 */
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
        val tokenEndpointHandler = AgentOAuthTokenEndpointHandler(authorizationStore, registeredClients)
        val resourceMetadata = PathPatternRequestMatcher.withDefaults()
            .matcher("${AgentOAuthEndpoints.RESOURCE_METADATA_PATH}/**")
        val authorize = PathPatternRequestMatcher.withDefaults()
            .matcher(HttpMethod.GET, AgentOAuthClosedEndpointsFilter.AUTHORIZE_PATH)

        http
            .securityMatcher(OrRequestMatcher(authorizationServer.endpointsMatcher, resourceMetadata))
            .with(authorizationServer) { server ->
                server.authorizationEndpoint { endpoint ->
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
                            // 동의를 건너뛰지 않는다(APP-886) — 같은 에이전트가 다시 와도 워크스페이스를 고르게 한다
                            it.setAuthorizationConsentRequired { true }
                        }
                    }
                }
                server.clientRegistrationEndpoint { endpoint ->
                    // 인증 없는 공개 등록(RFC 7591). 상한은 [AgentOAuthRegistrationLimitFilter] 가 본다
                    endpoint.openRegistrationAllowed(true)
                    endpoint.authenticationProviders { providers ->
                        providers.filterIsInstance<OAuth2ClientRegistrationAuthenticationProvider>().forEach {
                            it.setAuthenticationValidator(registrationValidator())
                            it.setRegisteredClientConverter(::toRegisteredClient)
                        }
                    }
                }
                server.tokenGenerator(AgentOAuthTokenGenerator(tokenCodec, properties, clock))
                // 공개 클라이언트의 갱신 요청(client_id 만)을 받는다(APP-887). SAS 는 code_verifier 가 있을 때만 받는다
                server.clientAuthentication { clientAuthentication ->
                    clientAuthentication.authenticationConverter(PublicClientRefreshAuthenticationConverter())
                    clientAuthentication.authenticationProvider(
                        PublicClientRefreshAuthenticationProvider(registeredClients),
                    )
                }
                server.tokenEndpoint { endpoint ->
                    endpoint.accessTokenRequestConverters { converters ->
                        // 코드 교환과 갱신 모두 resource 를 본다 — SAS 는 둘 다 검사하지 않는다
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
                server.authorizationServerMetadataEndpoint { endpoint ->
                    endpoint.authorizationServerMetadataCustomizer { metadata -> metadata.claims(::trimMetadata) }
                }
            }
            .authorizeHttpRequests {
                it.requestMatchers(resourceMetadata).permitAll()
                it.requestMatchers(HttpMethod.POST, AgentOAuthRegistrationLimitFilter.REGISTER_PATH).permitAll()
                it.anyRequest().authenticated()
            }
            // 쿠키로 상태를 바꾸는 요청이 이 체인에 없다 — 동의 제출은 닫혀 있고 동의는 쿠키 체인의 동의 API 가 받는다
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

    /**
     * 등록 요청 검증. SAS 기본 redirect·JWK 검증(위험한 scheme·fragment 거절)을 지난 뒤 우리 규칙을 본다. SAS 기본 scope
     * 검증기는 공개 등록에서 scope 를 전부 거절해, scope 를 넣어 등록하는 Codex 가 붙지 못한다(2026-10-05 실측) — 쓰지 않는다.
     */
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
                // 서명 키로 클라이언트를 인증하는 방식은 받지 않는다. 쓰지 않는 jwks_uri 를 받으면 길이 제한 없이
                // client_settings 에 실려 저장에서 터진다
                if (registration.jwkSetUrl != null ||
                    !AgentOAuthClientRules.isRegistrableAuthMethod(registration.tokenEndpointAuthenticationMethod)
                ) {
                    throw registrationError("invalid_client_metadata", "token_endpoint_auth_method·jwks_uri")
                }
            }

    /**
     * 인가 요청에 scope 가 없으면 받을 수 있는 범위 전부(`mcp:read`·`mcp:write`)로 채운다. scope 는 선택 파라미터인데, SAS 는
     * 비어 있으면 빈 채로 저장하고 동의 화면에도 빈 scope 를 넘긴다. 등록 클라이언트는 모두 두 범위를 받으므로 클라이언트마다
     * 등록 값을 찾지 않는다. 쓰기를 실제로 허락할지는 동의 화면에서 사람이 정한다(APP-1461).
     *
     * scope 가 있는데 `mcp:read` 가 빠졌으면(쓰기만 요청) 읽기를 더한다. 연결은 늘 읽기를 허락하므로, 요청에 읽기가 없으면
     * 허락할 범위가 요청의 부분집합이 아니게 되어 SAS 가 동의를 거절한다.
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

    /**
     * 등록한 클라이언트는 scope `mcp:read`·`mcp:write` 둘(APP-1461), PKCE 필수, 동의 필수다. 등록에서 하나만 요청해도 둘을 준다 —
     * 범위는 인가 요청과 동의가 정한다. 토큰 수명·형식은 APP-886·887 이 정한다.
     */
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

    /**
     * 로그인 안 된 인가 요청은 web 입구로 보낸다. 쿼리는 **받은 그대로**(인코딩된 원문) 넘긴다 — web 이 로그인을 확인한 뒤 같은
     * 쿼리로 server 인가 요청에 돌려보낸다(APP-888).
     */
    private fun webAuthorizeEntryPoint() = AuthenticationEntryPoint { request, response, _ ->
        val query = request.queryString?.let { "?$it" }.orEmpty()
        response.sendRedirect(endpoints.webAuthorize + query)
    }

    /**
     * 보호 리소스 메타데이터(RFC 9728). 기본값은 요청 주소로 `resource` 를 만들고 `authorization_servers` 를 비워 둔다 —
     * MCP 사양은 둘 다 요구한다. 설정의 공개 주소로 채운다.
     */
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

        /** loopback 은 포트만 달라도 받고, 그 밖은 SAS 기본 검증(정확히 일치)에 맡긴다. */
        val REDIRECT_URI_VALIDATOR = Consumer<OAuth2AuthorizationCodeRequestAuthenticationContext> { context ->
            val requested = context.getAuthentication<OAuth2AuthorizationCodeRequestAuthenticationToken>().redirectUri
            val registered = context.registeredClient.redirectUris
            if (requested == null || !AgentOAuthClientRules.matchesRegistered(requested, registered)) {
                OAuth2AuthorizationCodeRequestAuthenticationValidator.DEFAULT_REDIRECT_URI_VALIDATOR.accept(context)
            }
        }

        val SCOPE_VALIDATOR = OAuth2AuthorizationCodeRequestAuthenticationValidator.DEFAULT_SCOPE_VALIDATOR

        /**
         * 쓰지 않는 엔드포인트(토큰 조회·철회)와 쓰지 않는 방식을 메타데이터에서 뺀다. 공개 클라이언트가 붙으므로 `none` 을 더한다.
         */
        fun trimMetadata(claims: MutableMap<String, Any>) {
            listOf(
                OAuth2AuthorizationServerMetadataClaimNames.INTROSPECTION_ENDPOINT,
                OAuth2AuthorizationServerMetadataClaimNames.INTROSPECTION_ENDPOINT_AUTH_METHODS_SUPPORTED,
                OAuth2AuthorizationServerMetadataClaimNames.REVOCATION_ENDPOINT,
                OAuth2AuthorizationServerMetadataClaimNames.REVOCATION_ENDPOINT_AUTH_METHODS_SUPPORTED,
                // 서명 키를 두지 않는다 — 토큰은 불투명 값이고 OIDC 를 쓰지 않는다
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
