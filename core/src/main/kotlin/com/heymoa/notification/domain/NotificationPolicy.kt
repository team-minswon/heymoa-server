package com.heymoa.notification.domain

import com.heymoa.shared.domain.MailKind

data class NotificationPolicy(
    val category: Category,
    val nature: Nature,
    val channels: Set<NotificationChannel>,
    val required: Boolean,
    val defaultOn: Set<NotificationChannel>,
    val mailKind: MailKind? = null,
    val settingOwner: NotificationKind? = null,
) {
    enum class Category { WORKSPACE, MEETING, SUPPORT }

    enum class Nature { ACTION_REQUIRED, INFORMATIONAL }

    fun isChangeable(channel: NotificationChannel): Boolean = !required && settingOwner == null && channel in channels

    fun receives(channel: NotificationChannel, choice: Boolean, muteAll: Boolean, muteEmail: Boolean): Boolean =
        channel in channels &&
            (required || (choice && if (channel == NotificationChannel.WEB) !muteAll else !muteEmail))

    companion object {
        fun required(
            category: Category,
            nature: Nature,
            channels: Set<NotificationChannel>,
            mailKind: MailKind? = null,
        ) = NotificationPolicy(category, nature, channels, required = true, defaultOn = channels, mailKind = mailKind)

        fun optional(
            category: Category,
            nature: Nature,
            channels: Set<NotificationChannel>,
            mailKind: MailKind? = null,
        ) = NotificationPolicy(
            category,
            nature,
            channels,
            required = false,
            defaultOn = channels - NotificationChannel.EMAIL,
            mailKind = mailKind,
        )
    }
}
