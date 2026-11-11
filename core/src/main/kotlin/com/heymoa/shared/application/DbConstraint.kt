package com.heymoa.shared.application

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

    // 결제(PRO-75). 경쟁하는 두 명령 중 진 쪽이 이 이름으로 「이미 있다」를 알아본다
    BILLING_SUBSCRIPTION_WORKSPACE("uq_billing_subscriptions_workspace"),
    BILLING_CONTRACT_ACTIVE("uq_billing_contracts_active"),
    BILLING_CYCLE_OPEN("uq_billing_cycles_open"),
    BILLING_ATTEMPT_EFFECT_SLOT("uq_billing_payment_attempts_effect_slot"),
    BILLING_SETUP_IN_PROGRESS("uq_billing_setups_in_progress"),
    BILLING_COMMAND_REQUEST("uq_billing_commands_request"),
    BILLING_REFUND_EFFECT_SLOT("uq_billing_refunds_effect_slot"),
    ;

    companion object {
        /**
         * 기대한 제약을 어겼는가. **기대하지 않은 위반은 false 다** — 부르는 쪽이 다시 던져서
         * 500 과 알람으로 드러내야 한다. 외래키·NOT NULL 위반을 정상 응답으로 접으면 조용히 틀린다.
         */
        fun DataIntegrityViolationException.violates(vararg expected: DbConstraint): Boolean {
            val names = expected.mapTo(mutableSetOf()) { it.constraintName }
            return generateSequence<Throwable>(this) { it.cause }
                .mapNotNull { constraintNameOf(it) }
                .any { it in names }
        }

        /**
         * 공용 계층은 영속 구현(Hibernate)을 모른다. 원인 사슬의 예외 중 `getConstraintName()` 을 가진 것의 값을 읽는다 —
         * 실제로는 Hibernate 의 `ConstraintViolationException` 이다. 메서드 이름이 바뀌면 위반을 알아보지
         * 못해 409 대신 500 이 나가므로 실제 DB 를 쓰는 동시성 시험(`*IT`)이 깨진다.
         */
        private fun constraintNameOf(error: Throwable): String? = runCatching {
            error.javaClass.getMethod("getConstraintName").invoke(error) as? String
        }.getOrNull()
    }
}
