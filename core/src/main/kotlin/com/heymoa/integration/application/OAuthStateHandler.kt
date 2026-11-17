package com.heymoa.integration.application

import com.heymoa.integration.application.dto.IssuedState
import com.heymoa.integration.application.dto.OAuthState
import com.heymoa.integration.application.exception.InvalidOAuthStateException
import com.heymoa.shared.domain.ToolProvider
import org.springframework.stereotype.Component
import java.security.SecureRandom
import java.util.Base64

@Component
class OAuthStateHandler(private val stateCodec: OAuthStatePort) {
    private val random = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()

    fun issue(workspaceId: String, userId: String, provider: ToolProvider): IssuedState {
        val nonce = randomNonce()
        return IssuedState(state = stateCodec.encode(workspaceId, userId, provider, nonce), nonce = nonce)
    }

    fun issueDesktop(workspaceId: String, userId: String, provider: ToolProvider): IssuedState {
        val nonce = "desktop_" + randomNonce()
        return IssuedState(stateCodec.encode(workspaceId, userId, provider, nonce), nonce)
    }

    fun isDesktop(state: String): Boolean = stateCodec.decode(state).nonce.startsWith("desktop_")

    fun verify(state: String, expectedNonce: String?): OAuthState {
        val decoded = stateCodec.decode(state)
        if (expectedNonce.isNullOrBlank() || decoded.nonce != expectedNonce) {
            throw InvalidOAuthStateException("state nonce가 일치하지 않습니다.")
        }
        return decoded
    }

    private fun randomNonce(): String {
        val bytes = ByteArray(NONCE_BYTES)
        random.nextBytes(bytes)
        return encoder.encodeToString(bytes)
    }

    companion object {
        private const val NONCE_BYTES = 16
    }
}
