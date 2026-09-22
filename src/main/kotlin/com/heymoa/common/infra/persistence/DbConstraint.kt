package com.heymoa.common.infra.persistence

import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException

/**
 * 코드가 **이름으로 알아보는** DB 제약. 여기 없는 이름을 문자열로 맞추지 않는다.
 *
 * 이름이 마이그레이션과 어긋나면 알아보지 못한 위반이 캐치올까지 올라가 사용자가 409 대신
 * 500 을 받는다. 그것을 잡는 것이 `DbConstraintNameIT` 다 — 적용된 스키마와 대조한다.
 */
enum class DbConstraint(val constraintName: String) {
    TRANSCRIPTION_SESSION_OPEN("uk_transcription_sessions_note_open"),
    AGENT_CHAT_TURN_LIVE("uq_agent_chat_turns_live"),
    WORKSPACE_INVITATION_PENDING("uk_workspace_invitations_pending"),
    TOOL_CONNECTION_WORKSPACE_PROVIDER("uq_tool_connections_workspace_provider"),
    PROJECT_ANALYSIS_REQUEST_PK("pk_project_analysis_requests"),
    PROJECT_CONCEPT_SUMMARY_PK("pk_project_concept_summaries"),
    ;

    companion object {
        /**
         * 기대한 제약을 어겼는가. **기대하지 않은 위반은 false 다** — 부르는 쪽이 다시 던져서
         * 500 과 알람으로 드러내야 한다. 외래키·NOT NULL 위반을 정상 응답으로 접으면 조용히 틀린다.
         */
        fun DataIntegrityViolationException.violates(vararg expected: DbConstraint): Boolean {
            val names = expected.mapTo(mutableSetOf()) { it.constraintName }
            return generateSequence<Throwable>(this) { it.cause }
                .filterIsInstance<ConstraintViolationException>()
                .any { it.constraintName in names }
        }
    }
}
