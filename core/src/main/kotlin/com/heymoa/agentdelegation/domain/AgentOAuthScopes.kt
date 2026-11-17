package com.heymoa.agentdelegation.domain

object AgentOAuthScopes {
    const val READ = "mcp:read"
    const val WRITE = "mcp:write"

    val ALL: Set<String> = setOf(READ, WRITE)

    fun granted(allowsTaskChanges: Boolean): Set<String> = if (allowsTaskChanges) ALL else setOf(READ)
}
