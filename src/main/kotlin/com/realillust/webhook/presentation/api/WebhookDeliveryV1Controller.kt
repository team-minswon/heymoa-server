package com.realillust.webhook.presentation.api

import com.realillust.common.presentation.api.dto.PageParams
import com.realillust.common.presentation.api.dto.PageResponse
import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.UserPrincipal
import com.realillust.webhook.application.GetWebhookAttemptsService
import com.realillust.webhook.application.GetWebhookDeliveriesService
import com.realillust.webhook.presentation.api.dto.GetWebhookDeliveriesParams
import com.realillust.webhook.presentation.api.dto.WebhookAttemptListItemResponse
import com.realillust.webhook.presentation.api.dto.WebhookDeliveryListItemResponse
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/v1/organizations/{organizationPublicId}/webhook-deliveries")
class WebhookDeliveryV1Controller(
    private val getWebhookDeliveriesService: GetWebhookDeliveriesService,
    private val getWebhookAttemptsService: GetWebhookAttemptsService,
) {
    @GetMapping
    fun getWebhookDeliveries(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
        @ModelAttribute params: GetWebhookDeliveriesParams,
    ): ResponseEntity<AppResponse<PageResponse<WebhookDeliveryListItemResponse>>> {
        val pageParams = params.pageParams()
        val result = getWebhookDeliveriesService(
            userId = principal.userId,
            organizationPublicId = organizationPublicId,
            filter = params.toFilter(),
            cursor = pageParams.validatedCursor(),
            limit = pageParams.validatedLimit(),
        )
        val response = PageResponse(
            items = result.items.map(WebhookDeliveryListItemResponse::from),
            hasNext = result.hasNext,
            size = result.size,
            lastCursor = result.lastCursor,
        )

        return ResponseEntity.ok(AppResponse.success(response))
    }

    @GetMapping("/{deliveryId}/attempts")
    fun getWebhookAttempts(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
        @PathVariable deliveryId: UUID,
        @ModelAttribute pageParams: PageParams,
    ): ResponseEntity<AppResponse<PageResponse<WebhookAttemptListItemResponse>>> {
        val result = getWebhookAttemptsService(
            userId = principal.userId,
            organizationPublicId = organizationPublicId,
            deliveryId = deliveryId,
            cursor = pageParams.validatedCursor(),
            limit = pageParams.validatedLimit(),
        )
        val response = PageResponse(
            items = result.items.map(WebhookAttemptListItemResponse::from),
            hasNext = result.hasNext,
            size = result.size,
            lastCursor = result.lastCursor,
        )

        return ResponseEntity.ok(AppResponse.success(response))
    }
}
