package com.heymoa.integration.presentation.api.dto

import jakarta.validation.constraints.Pattern

data class DesktopConnectionTicketRequest(@field:Pattern(regexp = "[A-Za-z0-9_-]{32,128}") val state: String)
data class DesktopConnectionTicketResponse(val authorizeUrl: String)
