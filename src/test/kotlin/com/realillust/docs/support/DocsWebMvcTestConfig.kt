package com.realillust.docs.support

import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.core.MethodParameter
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

@TestConfiguration
class DocsWebMvcTestConfig : WebMvcConfigurer {

    override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
        resolvers.add(DocsAuthenticationPrincipalArgumentResolver())
        resolvers.add(AuthenticationPrincipalArgumentResolver())
    }

    private class DocsAuthenticationPrincipalArgumentResolver : HandlerMethodArgumentResolver {
        override fun supportsParameter(parameter: MethodParameter): Boolean =
            parameter.hasParameterAnnotation(AuthenticationPrincipal::class.java)

        override fun resolveArgument(
            parameter: MethodParameter,
            mavContainer: ModelAndViewContainer?,
            webRequest: NativeWebRequest,
            binderFactory: WebDataBinderFactory?,
        ): Any? = webRequest
            .getNativeRequest(HttpServletRequest::class.java)
            ?.getAttribute(DOCS_PRINCIPAL_ATTRIBUTE)
    }

    companion object {
        const val DOCS_PRINCIPAL_ATTRIBUTE = "docs.principal"
    }
}
