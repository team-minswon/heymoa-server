package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.RealtimeTicketPort
import com.heymoa.auth.presentation.api.dto.RealtimeTicketResponse
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

/** 실시간 소켓 연결 티켓 발급(APP-1546). 쿠키 인증 체인 안에 있다. */
@RestController
class RealtimeTicketController(private val realtimeTicketPort: RealtimeTicketPort) {
    @PostMapping("/v1/realtime/tickets")
    fun issue(@AuthenticationPrincipal principal: UserPrincipal): ResponseEntity<AppResponse<RealtimeTicketResponse>> {
        val ticket = realtimeTicketPort.issue(principal.userId)
        return ResponseEntity.ok(AppResponse.success(RealtimeTicketResponse(ticket.value, ticket.expiresAt)))
    }
}
