package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.WithdrawAccountService
import com.heymoa.auth.presentation.api.dto.AccountDeletionPlanResponse
import com.heymoa.auth.presentation.api.dto.AccountDeletionPlanWorkspaceResponse
import com.heymoa.auth.presentation.api.dto.DeleteAccountRequest
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.workspace.application.GetAccountDeletionPlanService
import com.heymoa.workspace.application.exception.DeletionPlanChangedException
import jakarta.validation.Valid
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class AccountController(
    private val getAccountDeletionPlanService: GetAccountDeletionPlanService,
    private val withdrawAccountService: WithdrawAccountService,
    private val authCookieWriter: AuthCookieWriter,
) {
    @GetMapping("/v1/users/me/deletion-plan")
    fun getDeletionPlan(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<AccountDeletionPlanResponse>> {
        val response = AccountDeletionPlanResponse(
            getAccountDeletionPlanService(principal.userId).map(AccountDeletionPlanWorkspaceResponse::from),
        )
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @DeleteMapping("/v1/users/me")
    fun deleteAccount(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: DeleteAccountRequest,
    ): ResponseEntity<AppResponse<Unit>> {
        val decisions = request.workspaces.groupBy { requireNotNull(it.workspaceId) }.mapValues { (_, list) ->
            val only = list.singleOrNull() ?: throw DeletionPlanChangedException()
            WithdrawAccountService.Decision(requireNotNull(only.decision), only.successorUserId)
        }
        withdrawAccountService(
            WithdrawAccountService.Command(
                userId = principal.userId,
                confirmation = requireNotNull(request.confirmation),
                decisions = decisions,
                reasonCode = request.reason?.code,
                reasonDetail = request.reason?.detail,
            ),
        )
        return ResponseEntity.noContent()
            .header(HttpHeaders.SET_COOKIE, authCookieWriter.createExpiredAccessTokenCookie().toString())
            .header(HttpHeaders.SET_COOKIE, authCookieWriter.createExpiredRefreshTokenCookie().toString())
            .build()
    }
}
