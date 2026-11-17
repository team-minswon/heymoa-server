package com.heymoa.shared.application

import org.springframework.dao.DataIntegrityViolationException

enum class DbConstraint(val constraintName: String) {
    TRANSCRIPTION_SESSION_OPEN("uk_transcription_sessions_note_open"),
    AGENT_CHAT_TURN_LIVE("uq_agent_chat_turns_live"),
    WORKSPACE_INVITATION_PENDING("uk_workspace_invitations_pending"),
    TOOL_CONNECTION_WORKSPACE_PROVIDER("uq_tool_connections_workspace_provider"),
    ;

    companion object {
        fun DataIntegrityViolationException.violates(vararg expected: DbConstraint): Boolean {
            val names = expected.mapTo(mutableSetOf()) { it.constraintName }
            return generateSequence<Throwable>(this) { it.cause }
                .mapNotNull { constraintNameOf(it) }
                .any { it in names }
        }

        /**
         * 공용 계층은 Hibernate 를 몰라 원인 사슬에서 `getConstraintName()` 을 가진 예외(실제로는 Hibernate `ConstraintViolationException`)의
         * 값을 읽습니다.
         */
        private fun constraintNameOf(error: Throwable): String? = runCatching {
            error.javaClass.getMethod("getConstraintName").invoke(error) as? String
        }.getOrNull()
    }
}
