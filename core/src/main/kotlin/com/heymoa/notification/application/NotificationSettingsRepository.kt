package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.notification.domain.NotificationSettings
import java.time.Instant

interface NotificationSettingsRepository {
    /** 행이 없으면 기본 설정입니다. 정책 표에 없는 종류의 행은 무시합니다. */
    fun find(userId: String): NotificationSettings

    fun saveMutes(userId: String, muteAll: Boolean, muteEmail: Boolean)

    fun savePreference(userId: String, kind: NotificationKind, channel: NotificationChannel, enabled: Boolean)

    /** 종류별 선택을 지우고 두 전체 끄기를 풉니다. 수신거부 무효화 번호는 남깁니다. */
    fun reset(userId: String)

    /** 지금 값과 같으면 아무것도 쓰지 않고 false 입니다. 동시 요청에서도 실제로 바꾼 한 요청만 true 를 받습니다. */
    fun changeMarketingConsent(userId: String, agreed: Boolean, now: Instant): Boolean

    fun countMarketingConsentsAgreedBefore(agreedBefore: Instant): Long
}
