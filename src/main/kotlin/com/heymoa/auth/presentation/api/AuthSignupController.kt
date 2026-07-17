package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.GetSignupContextService
import com.heymoa.auth.application.exception.SignupTicketException
import com.heymoa.auth.presentation.api.dto.SignupContextResponse
import com.heymoa.common.presentation.api.response.AppResponse
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class AuthSignupController(
    private val getSignupContextService: GetSignupContextService,
    private val authCookieWriter: AuthCookieWriter,
) {
    @GetMapping("/v1/auth/signup/context")
    fun getContext(
        @CookieValue(name = "\${auth.signup-ticket.cookie.name}", required = false)
        rawToken: String?,
        servletResponse: HttpServletResponse,
    ): ResponseEntity<AppResponse<SignupContextResponse>> {
        val result = withSignupTicketCookiePolicy(servletResponse) {
            getSignupContextService(rawToken)
        }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(AppResponse.success(SignupContextResponse.from(result)))
    }

    private fun <T> withSignupTicketCookiePolicy(response: HttpServletResponse, block: () -> T): T = try {
        block()
    } catch (exception: SignupTicketException) {
        response.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createExpiredSignupTicketCookie().toString(),
        )
        throw exception
    }
}
