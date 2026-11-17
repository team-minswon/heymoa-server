package com.heymoa.integration.application.dto

import com.heymoa.shared.domain.ToolProvider
import org.springframework.web.util.UriComponentsBuilder

data class DesktopConnectionClaim(val state: String, val provider: ToolProvider) {
    fun callbackUri(status: String): String = UriComponentsBuilder.fromUriString("app.heymoa:/integrations/callback")
        .queryParam("state", state)
        .queryParam("provider", provider.name)
        .queryParam("status", status)
        .build()
        .toUriString()
}
