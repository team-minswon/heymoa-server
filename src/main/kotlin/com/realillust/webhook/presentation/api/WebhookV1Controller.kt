package com.realillust.webhook.presentation.api

import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.UserPrincipal
import com.realillust.webhook.application.CreateWebhookEndpointService
import com.realillust.webhook.application.DeleteWebhookEndpointService
import com.realillust.webhook.application.GetWebhookEndpointsService
import com.realillust.webhook.application.UpdateWebhookEndpointService
import com.realillust.webhook.application.dto.CreateWebhookEndpointCommand
import com.realillust.webhook.application.dto.UpdateWebhookEndpointCommand
import com.realillust.webhook.application.dto.WebhookEndpointResult
import com.realillust.webhook.presentation.api.dto.GetWebhookEndpointsParams
import com.realillust.webhook.presentation.api.dto.WebhookEndpointRequest
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.*

@RestController
@RequestMapping("/v1/organizations/{organizationId}/webhooks")
class WebhookV1Controller(
    private val createWebhookEndpointService: CreateWebhookEndpointService,
    private val getWebhookEndpointsService: GetWebhookEndpointsService,
    private val updateWebhookEndpointService: UpdateWebhookEndpointService,
    private val deleteWebhookEndpointService: DeleteWebhookEndpointService,
) {
    @PostMapping
    fun createWebhookEndpoint(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationId: String,
        @Valid @RequestBody request: WebhookEndpointRequest,
    ): ResponseEntity<AppResponse<WebhookEndpointResult>> {
        val command = CreateWebhookEndpointCommand(
            userId = principal.userId,
            organizationPublicId = organizationId,
            url = request.url,
            enabled = request.enabled,
            secret = request.secret,
        )
        val result = createWebhookEndpointService(command)
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(result))
    }

    @GetMapping
    fun getWebhookEndpoints(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationId: String,
        @ModelAttribute params: GetWebhookEndpointsParams,
    ): ResponseEntity<AppResponse<List<WebhookEndpointResult>>> {
        val result = getWebhookEndpointsService(
            userId = principal.userId,
            organizationPublicId = organizationId,
            enabled = params.enabled,
        )
        val response = result

        return ResponseEntity.ok(AppResponse.success(response))
    }

    @PatchMapping("/{webhookId}")
    fun updateWebhookEndpoint(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationId: String,
        @PathVariable webhookId: UUID,
        @Valid @RequestBody request: WebhookEndpointRequest,
    ): ResponseEntity<AppResponse<WebhookEndpointResult>> {
        val command = UpdateWebhookEndpointCommand(
            userId = principal.userId,
            organizationPublicId = organizationId,
            endpointPublicId = webhookId,
            url = request.url,
            enabled = request.enabled,
            secret = request.secret,
        )
        val result = updateWebhookEndpointService(command)
        return ResponseEntity.ok(AppResponse.success(result))
    }

    @DeleteMapping("/{webhookId}")
    fun deleteWebhookEndpoint(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationId: String,
        @PathVariable webhookId: UUID,
    ): ResponseEntity<AppResponse<Unit>> {
        deleteWebhookEndpointService(
            userId = principal.userId,
            organizationPublicId = organizationId,
            endpointPublicId = webhookId,
        )
        val response = Unit
        return ResponseEntity.ok(AppResponse.success(response))
    }
}
