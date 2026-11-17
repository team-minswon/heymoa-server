package com.heymoa.shared.application

enum class ProductEventName(val rules: Map<String, PropertyRule>? = null) {
    USER_SIGNED_UP,
    MEETING_ANALYSIS_COMPLETED,
    MEETING_ANALYSIS_FAILED,
    DIARIZATION_COMPLETED,
    DIARIZATION_FAILED,
    RECORDING_INTERRUPTED,
    DESKTOP_LOGIN_COMPLETED,
    AGENT_FIRST_USED,

    INVITATION_EMAIL_SENT,

    MEETING_PAUSED_REMINDER_SENT(mapOf("idle_days" to PropertyRule.Count, "late" to PropertyRule.Flag)),

    MEETING_AUTO_ENDED(mapOf("idle_days" to PropertyRule.Count, "reminded" to PropertyRule.Flag)),

    MEETING_AUTO_END_NOTICE_SENT(mapOf("idle_days" to PropertyRule.Count)),

    NOTIFICATION_CREATED(mapOf("type" to PropertyRule.EnumName)),

    NOTIFICATION_MAIL_SKIPPED(
        mapOf(
            "kind" to PropertyRule.EnumName,
            "reason" to PropertyRule.OneOf(
                "no_recipient",
                "no_email",
                "not_member",
                "muted",
                "opted_out",
                "recipient_invalid",
                "delivery_failed",
            ),
        ),
    ),

    EMAIL_UNSUBSCRIBED(mapOf("kind" to PropertyRule.EnumName, "via" to PropertyRule.OneOf("link", "one_click"))),

    ACCOUNT_DELETED,

    CHAT_TITLE_GENERATED(mapOf("outcome" to PropertyRule.OneOf("applied", "discarded", "failed"))),

    MARKETING_CONSENT_CHANGED(mapOf("agreed" to PropertyRule.Flag)),

    BILLING_CARD_SUBMITTED(mapOf("purpose" to PropertyRule.OneOf("purchase", "replace"))),

    BILLING_CARD_REJECTED(
        mapOf(
            "purpose" to PropertyRule.OneOf("purchase", "replace"),
            "reason" to PropertyRule.OneOf("rate_limited", "in_progress", "state_changed"),
        ),
    ),

    BILLING_PAYMENT_APPROVED(
        mapOf("kind" to PropertyRule.OneOf("purchase", "renewal"), "amount_krw" to PropertyRule.Count),
    ),

    BILLING_PAYMENT_DECLINED(
        mapOf(
            "kind" to PropertyRule.OneOf("purchase", "renewal"),
            "reason" to PropertyRule.OneOf("card", "key_missing", "no_method", "operator", "not_found"),
        ),
    ),

    BILLING_PAYMENT_REFUNDED(
        mapOf(
            "origin" to PropertyRule.OneOf("operator", "reconciliation", "compensation"),
            "amount_krw" to PropertyRule.Count,
        ),
    ),

    BILLING_SUBSCRIPTION_ENDED(
        mapOf(
            "reason" to
                PropertyRule.OneOf("canceled", "policy_changed", "no_method", "renewal_overdue", "unpaid", "refunded"),
        ),
    ),
    ;

    val wire: String get() = name.lowercase()
}

data class ProductEvent(
    val name: ProductEventName,
    val userId: String,
    val workspaceId: String? = null,
    val properties: Map<String, Any> = emptyMap(),
) {
    init {
        properties.keys.forEach { key ->
            val normalized = key.lowercase().replace("_", "")
            require(FORBIDDEN_KEY_PARTS.none { it in normalized }) { "제품 사건에 실을 수 없는 속성: event=${name.wire}, key=$key" }
        }
        name.rules?.let { rules ->
            require(properties.keys == rules.keys) { "제품 사건 속성 키가 다르다: event=${name.wire}, keys=${properties.keys}" }
            properties.forEach { (key, value) ->
                require(rules.getValue(key).accepts(value)) { "제품 사건 속성 값이 규칙과 다르다: event=${name.wire}, key=$key" }
            }
        }
    }

    private companion object {
        val FORBIDDEN_KEY_PARTS = listOf("noteid", "email", "name", "title")
    }
}

sealed interface PropertyRule {
    fun accepts(value: Any): Boolean

    data object Count : PropertyRule {
        override fun accepts(value: Any) = (value is Int || value is Long) && (value as Number).toLong() >= 0
    }

    data object Flag : PropertyRule {
        override fun accepts(value: Any) = value is Boolean
    }

    data object EnumName : PropertyRule {
        private val pattern = Regex("[a-z][a-z0-9_]*")

        override fun accepts(value: Any) = value is String && pattern.matches(value)
    }

    class OneOf(vararg values: String) : PropertyRule {
        private val allowed = values.toSet()

        override fun accepts(value: Any) = value in allowed
    }
}

interface ProductEventPort {
    fun capture(event: ProductEvent)
}
