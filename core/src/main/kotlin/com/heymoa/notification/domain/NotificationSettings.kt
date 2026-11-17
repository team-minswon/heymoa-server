package com.heymoa.notification.domain

data class NotificationSettings(
    val muteAll: Boolean = false,
    val muteEmail: Boolean = false,
    val choices: Map<Pair<NotificationKind, NotificationChannel>, Boolean> = emptyMap(),
    val unsubscribeTokenVersion: Int = 0,
    val marketingEmail: MarketingConsent = MarketingConsent(),
) {
    fun choice(kind: NotificationKind, channel: NotificationChannel): Boolean {
        val policy = kind.policy
        if (channel !in policy.channels) return false
        if (policy.required) return true
        val owner = policy.settingOwner ?: kind
        return choices[owner to channel] ?: (channel in owner.policy.defaultOn)
    }

    fun receives(kind: NotificationKind, channel: NotificationChannel): Boolean =
        kind.policy.receives(channel, choice(kind, channel), muteAll, muteEmail)

    companion object {
        val items: List<NotificationKind> = NotificationKind.entries.filter { it.policy.settingOwner == null }
    }
}
