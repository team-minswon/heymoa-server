package com.heymoa.agentchat.application.dto

data class ToolCredentialsResult(val credentials: Map<String, String>) {
    override fun toString(): String = "ToolCredentialsResult(providers=${credentials.keys}, values=***MASKED***)"
}
