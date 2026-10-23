package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.WithdrawAccountService
import com.heymoa.auth.presentation.api.dto.AccountDeletionPlanResponse
import com.heymoa.auth.presentation.api.dto.AccountDeletionPlanWorkspaceResponse
import com.heymoa.auth.presentation.api.dto.DeleteAccountRequest
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.ReauthProofCookies
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.workspace.application.GetAccountDeletionPlanService
import com.heymoa.workspace.application.exception.DeletionPlanChangedException
import jakarta.validation.Valid
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/** 계정 탈퇴(PRO-69, APP-1381). 처리 목록 조회와 탈퇴 요청. */
@RestController
class AccountController(
    private val getAccountDeletionPlanService: GetAccountDeletionPlanService,
    private val withdrawAccountService: WithdrawAccountService,
    private val authCookieWriter: AuthCookieWriter,
    private val reauthProofCookies: ReauthProofCookies,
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

    /** 성공하면 이 브라우저의 로그인·증명 쿠키를 지운다. 다른 기기는 토큰 검증과 실시간 연결 종료가 끊는다. */
    @DeleteMapping("/v1/users/me")
    fun deleteAccount(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: DeleteAccountRequest,
        @CookieValue(ReauthProofCookies.NAME, required = false) reauthProof: String?,
    ): ResponseEntity<AppResponse<Unit>> {
        val decisions = request.workspaces.groupBy { requireNotNull(it.workspaceId) }.mapValues { (_, list) ->
            // 같은 워크스페이스를 두 번 고르면 화면이 본 목록이 아니다
            val only = list.singleOrNull() ?: throw DeletionPlanChangedException()
            WithdrawAccountService.Decision(requireNotNull(only.decision), only.successorUserId)
        }
        withdrawAccountService(
            WithdrawAccountService.Command(
                userId = principal.userId,
                confirmation = requireNotNull(request.confirmation),
                reauthProof = reauthProof,
                decisions = decisions,
                reasonCode = request.reason?.code,
                reasonDetail = request.reason?.detail,
            ),
        )
        return ResponseEntity.noContent()
            .header(HttpHeaders.SET_COOKIE, authCookieWriter.createExpiredAccessTokenCookie().toString())
            .header(HttpHeaders.SET_COOKIE, authCookieWriter.createExpiredRefreshTokenCookie().toString())
            .header(HttpHeaders.SET_COOKIE, reauthProofCookies.expire().toString())
            .build()
    }
}
