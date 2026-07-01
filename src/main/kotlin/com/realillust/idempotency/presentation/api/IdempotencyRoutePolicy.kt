package com.realillust.idempotency.presentation.api

import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpMethod
import org.springframework.stereotype.Component

@Component
class IdempotencyRoutePolicy {
    fun resolveRouteId(request: HttpServletRequest): String? {
        if (!request.method.equals(HttpMethod.POST.name(), ignoreCase = true)) {
            return null
        }

        val path = request.servletPath
        return if (path == ANALYSES_PATH) {
            "POST $ANALYSES_PATH"
        } else {
            null
        }
    }

    companion object {
        private const val ANALYSES_PATH = "/v1/analyses"
    }
}
