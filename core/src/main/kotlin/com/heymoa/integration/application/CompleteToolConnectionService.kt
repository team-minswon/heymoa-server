package com.heymoa.integration.application

import com.heymoa.shared.application.DbConstraint
import com.heymoa.shared.application.DbConstraint.Companion.violates
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service

@Service
class CompleteToolConnectionService(
    private val oAuthStateHandler: OAuthStateHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val tokenClient: OAuthTokenPort,
    private val persistToolConnectionHandler: PersistToolConnectionHandler,
) {
    operator fun invoke(state: String, nonce: String?, code: String): ToolProvider {
        val decoded = oAuthStateHandler.verify(state, nonce)
        workspaceAccessHandler.requireAdmin(decoded.workspaceId, decoded.userId)
        val token = tokenClient.exchangeAuthorizationCode(decoded.provider, code)
        try {
            persistToolConnectionHandler.upsert(decoded.workspaceId, decoded.provider, decoded.userId, token)
        } catch (e: DataIntegrityViolationException) {
            if (!e.violates(DbConstraint.TOOL_CONNECTION_WORKSPACE_PROVIDER)) throw e
            persistToolConnectionHandler.upsert(decoded.workspaceId, decoded.provider, decoded.userId, token)
        }
        return decoded.provider
    }
}
