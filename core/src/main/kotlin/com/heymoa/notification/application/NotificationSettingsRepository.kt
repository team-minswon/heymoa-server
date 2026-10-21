package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.notification.domain.NotificationSettings

interface NotificationSettingsRepository {
    /** 행이 없으면 기본 설정이다. 정책 표에 없는 종류의 행은 무시한다. */
    fun find(userId: String): NotificationSettings

    /** 두 전체 끄기를 쓴다. 종류별 선택과 수신거부 무효화 번호는 건드리지 않는다. */
    fun saveMutes(userId: String, muteAll: Boolean, muteEmail: Boolean)

    /** (종류, 채널) 하나의 선택을 쓴다. 같은 값을 다시 써도 결과가 같다. 수신거부(I13)도 이것으로 메일을 끈다. */
    fun savePreference(userId: String, kind: NotificationKind, channel: NotificationChannel, enabled: Boolean)

    /** 종류별 선택을 지우고 두 전체 끄기를 푼다. 수신거부 무효화 번호는 남긴다 — 되돌린 옛 링크가 다시 살아나지 않게. */
    fun reset(userId: String)
}
