package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.ConfirmSignupService
import com.heymoa.auth.application.GetSignupContextService
import com.heymoa.auth.application.dto.ConfirmSignupCommand
import com.heymoa.auth.application.exception.SignupConflictException
import com.heymoa.auth.application.exception.SignupTicketException
import com.heymoa.auth.presentation.api.dto.ConfirmSignupRequest
import com.heymoa.auth.presentation.api.dto.ConfirmSignupResponse
import com.heymoa.auth.presentation.api.dto.SignupContextResponse
import com.heymoa.common.presentation.api.response.AppResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.validation.Valid
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

@RestController
class AuthSignupController(
    private val getSignupContextService: GetSignupContextService,
    private val confirmSignupService: ConfirmSignupService,
    private val authCookieWriter: AuthCookieWriter,
    private val signupOriginValidator: SignupOriginValidator,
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

    @PostMapping("/v1/auth/signup/confirm", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun confirm(
        @RequestHeader(HttpHeaders.ORIGIN, required = false)
        origin: String?,
        @RequestHeader(HttpHeaders.USER_AGENT, required = false)
        userAgent: String?,
        @CookieValue(name = "\${auth.signup-ticket.cookie.name}", required = false)
        rawToken: String?,
        @Valid @RequestBody
        request: ConfirmSignupRequest,
        httpRequest: HttpServletRequest,
        servletResponse: HttpServletResponse,
    ): ResponseEntity<AppResponse<ConfirmSignupResponse>> {
        signupOriginValidator.validate(origin)
        val result = withSignupTicketCookiePolicy(servletResponse) {
            try {
                confirmSignupService(
                    ConfirmSignupCommand(
                        rawSignupTicket = rawToken,
                        name = request.name,
                        ipAddress = getClientIp(httpRequest),
                        userAgent = userAgent,
                    ),
                )
            } catch (_: DataIntegrityViolationException) {
                throw SignupConflictException()
            }
        }
        servletResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createAccessTokenCookie(result.accessToken).toString(),
        )
        servletResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createRefreshTokenCookie(result.refreshToken).toString(),
        )
        servletResponse.addHeader(
            HttpHeaders.SET_COOKIE,
            authCookieWriter.createExpiredSignupTicketCookie().toString(),
        )
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(AppResponse.success(ConfirmSignupResponse.from(result)))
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

    private fun getClientIp(request: HttpServletRequest): String {
        val xff = request.getHeader("X-Forwarded-For")
        if (!xff.isNullOrBlank()) {
            return xff.split(",")[0].trim()
        }
        return request.remoteAddr
    }
}
