package com.heymoa.integration.application.dto

import com.heymoa.shared.domain.ToolProvider
import org.springframework.web.util.UriComponentsBuilder

/** 소비한 데스크톱 연결 흐름. 앱이 기다리는 `state` 와 연결한 provider 를 싣는다. */
data class DesktopConnectionClaim(val state: String, val provider: ToolProvider) {
    /** 앱으로 돌아가는 딥링크. [status] 는 `success`·`error`. */
    fun callbackUri(status: String): String = UriComponentsBuilder.fromUriString("app.heymoa:/integrations/callback")
        .queryParam("state", state)
        .queryParam("provider", provider.name)
        .queryParam("status", status)
        .build()
        .toUriString()
}
