package com.realillust.webhook.presentation.api

import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.UserPrincipal
import com.realillust.webhook.application.WebhookEndpointService
import com.realillust.webhook.application.dto.CreateWebhookEndpointCommand
import com.realillust.webhook.application.dto.UpdateWebhookEndpointCommand
import com.realillust.webhook.presentation.api.dto.WebhookEndpointRequest
import com.realillust.webhook.presentation.api.dto.WebhookEndpointResponse
import com.realillust.webhook.presentation.api.dto.toResponse
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/v1/organizations/{organizationId}/webhooks")
class WebhookV1Controller(private val webhookEndpointService: WebhookEndpointService) {
    @PostMapping
    fun create(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationId: String,
        @Valid @RequestBody request: WebhookEndpointRequest,
    ): ResponseEntity<AppResponse<WebhookEndpointResponse>> {
        val command = CreateWebhookEndpointCommand(
            userId = principal.userId,
            organizationPublicId = organizationId,
            url = request.url,
            enabled = request.enabled,
            secret = request.secret,
        )
        val result = webhookEndpointService.create(command)
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(result.toResponse()))
    }

    @GetMapping
    fun list(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationId: String,
    ): ResponseEntity<AppResponse<List<WebhookEndpointResponse>>> {
        val result = webhookEndpointService.list(principal.userId, organizationId).map { it.toResponse() }
        return ResponseEntity.ok(AppResponse.success(result))
    }

    @PatchMapping("/{webhookId}")
    fun update(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationId: String,
        @PathVariable webhookId: UUID,
        @Valid @RequestBody request: WebhookEndpointRequest,
    ): ResponseEntity<AppResponse<WebhookEndpointResponse>> {
        val command = UpdateWebhookEndpointCommand(
            userId = principal.userId,
            organizationPublicId = organizationId,
            endpointPublicId = webhookId,
            url = request.url,
            enabled = request.enabled,
            secret = request.secret,
        )
        val result = webhookEndpointService.update(command)
        return ResponseEntity.ok(AppResponse.success(result.toResponse()))
    }

    @DeleteMapping("/{webhookId}")
    fun delete(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationId: String,
        @PathVariable webhookId: UUID,
    ): ResponseEntity<AppResponse<Unit>> {
        webhookEndpointService.delete(principal.userId, organizationId, webhookId)
        return ResponseEntity.ok(AppResponse.success(Unit))
    }
}
