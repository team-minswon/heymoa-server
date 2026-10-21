package com.heymoa.notification.presentation.api.dto

import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.notification.domain.NotificationSettings

data class NotificationSettingsResponse(val muteAll: Boolean, val muteEmail: Boolean, val items: List<Item>) {
    /** 설정 화면 한 줄. 채널은 늘 WEB·EMAIL 둘이고 제공하지 않는 채널은 `provided = false` 다. */
    data class Item(val type: NotificationKind, val required: Boolean, val channels: List<Channel>)

    /** [enabled] 는 사용자의 선택(전체 끄기가 가리기 전), [effective] 는 지금 실제로 받는지다. */
    data class Channel(
        val channel: NotificationChannel,
        val provided: Boolean,
        val enabled: Boolean,
        val effective: Boolean,
    )

    companion object {
        fun from(settings: NotificationSettings) = NotificationSettingsResponse(
            muteAll = settings.muteAll,
            muteEmail = settings.muteEmail,
            items = NotificationSettings.items.map { kind ->
                Item(
                    type = kind,
                    required = kind.policy.required,
                    channels = NotificationChannel.entries.map { channel ->
                        Channel(
                            channel = channel,
                            provided = channel in kind.policy.channels,
                            enabled = settings.choice(kind, channel),
                            effective = settings.receives(kind, channel),
                        )
                    },
                )
            },
        )
    }
}
