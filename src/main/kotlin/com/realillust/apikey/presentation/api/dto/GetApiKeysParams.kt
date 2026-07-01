package com.realillust.apikey.presentation.api.dto

import com.realillust.apikey.application.ApiKeyStatusFilter

data class GetApiKeysParams(val status: String = "active", val limit: Int = 50) {
    fun toStatusFilter(): ApiKeyStatusFilter = when (status.lowercase()) {
        "active" -> ApiKeyStatusFilter.ACTIVE
        "revoked" -> ApiKeyStatusFilter.REVOKED
        "all" -> ApiKeyStatusFilter.ALL
        else -> ApiKeyStatusFilter.ACTIVE
    }
}
