package com.heymoa.integration.presentation.api.dto

import com.heymoa.integration.application.dto.ToolConnectionStatusResult

data class ToolConnectionsResponse(val integrations: List<ToolConnectionResponse>) {
    companion object {
        fun from(results: List<ToolConnectionStatusResult>): ToolConnectionsResponse =
            ToolConnectionsResponse(results.map(ToolConnectionResponse::from))
    }
}
