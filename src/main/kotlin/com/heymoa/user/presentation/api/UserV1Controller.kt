package com.heymoa.user.presentation.api

import com.heymoa.common.presentation.api.openapi.OpenApiConfig
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.user.application.GetCurrentUserInfoService
import com.heymoa.user.presentation.api.response.CurrentUserInfoResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/users")
@Tag(name = "User", description = "사용자 API")
class UserV1Controller(private val getCurrentUserInfoService: GetCurrentUserInfoService) {

    @GetMapping("/me")
    @Operation(
        summary = "현재 사용자 조회",
        description = "access_token 쿠키로 인증된 현재 사용자 정보를 조회합니다.",
    )
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "현재 사용자 조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "401", description = "인증 쿠키가 없거나 유효하지 않음"),
            ApiResponse(responseCode = "404", description = "사용자를 찾을 수 없음"),
            ApiResponse(responseCode = "500", description = "서버 내부 오류"),
        ],
    )
    fun getCurrentUserInfo(
        @Parameter(hidden = true)
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<CurrentUserInfoResponse>> {
        val projection = getCurrentUserInfoService(userId = principal.userId)
        val response = CurrentUserInfoResponse.from(projection)

        return ResponseEntity.ok(AppResponse.success(response))
    }
}
