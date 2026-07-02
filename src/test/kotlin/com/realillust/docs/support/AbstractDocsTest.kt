package com.realillust.docs.support

import com.realillust.common.presentation.api.security.UserPrincipal
import com.realillust.common.presentation.api.security.apikey.ApiKeyAuthenticationToken
import com.realillust.common.presentation.api.security.apikey.ApiKeyPrincipal
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.http.MediaType
import org.springframework.restdocs.RestDocumentationContextProvider
import org.springframework.restdocs.RestDocumentationExtension
import org.springframework.restdocs.mockmvc.MockMvcRestDocumentation.documentationConfiguration
import org.springframework.restdocs.operation.preprocess.Preprocessors.prettyPrint
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders

@ExtendWith(RestDocumentationExtension::class)
abstract class AbstractDocsTest : AbstractWebTest() {

    @BeforeEach
    fun setUpRestDocs(restDocumentation: RestDocumentationContextProvider) {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
            .apply<DefaultMockMvcBuilder>(
                documentationConfiguration(restDocumentation)
                    .operationPreprocessors()
                    .withRequestDefaults(prettyPrint())
                    .withResponseDefaults(prettyPrint()),
            )
            .build()
    }

    @AfterEach
    fun clearSecurityContext() {
        SecurityContextHolder.clearContext()
    }

    protected fun postJson(path: String, body: Any): MockHttpServletRequestBuilder = post(path)
        .contentType(MediaType.APPLICATION_JSON)
        .accept(MediaType.APPLICATION_JSON)
        .characterEncoding(Charsets.UTF_8.name())
        .content(objectMapper.writeValueAsString(body))

    protected fun getJson(path: String): MockHttpServletRequestBuilder = get(path)
        .accept(MediaType.APPLICATION_JSON)

    protected fun getJson(path: String, vararg uriVariables: Any): MockHttpServletRequestBuilder =
        get(path, *uriVariables)
            .accept(MediaType.APPLICATION_JSON)

    protected fun apiKeyAuthentication(): RequestPostProcessor = RequestPostProcessor { request ->
        request.setAttribute(
            DocsWebMvcTestConfig.DOCS_PRINCIPAL_ATTRIBUTE,
            ApiKeyPrincipal(
                organizationId = 1L,
                apiKeyId = 1L,
                keyId = "api_key_test",
            ),
        )
        request
    }

    protected fun userAuthentication(userId: Long = 1L): RequestPostProcessor = RequestPostProcessor { request ->
        request.setAttribute(DocsWebMvcTestConfig.DOCS_PRINCIPAL_ATTRIBUTE, UserPrincipal(userId = userId))
        request
    }
}
