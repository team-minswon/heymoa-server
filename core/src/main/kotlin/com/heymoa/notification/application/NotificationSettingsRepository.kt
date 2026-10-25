package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.notification.domain.NotificationSettings
import java.time.Instant

interface NotificationSettingsRepository {
    /** 행이 없으면 기본 설정이다. 정책 표에 없는 종류의 행은 무시한다. */
    fun find(userId: String): NotificationSettings

    /** 두 전체 끄기를 쓴다. 종류별 선택과 수신거부 무효화 번호는 건드리지 않는다. */
    fun saveMutes(userId: String, muteAll: Boolean, muteEmail: Boolean)

    /** (종류, 채널) 하나의 선택을 쓴다. 같은 값을 다시 써도 결과가 같다. 수신거부(I13)도 이것으로 메일을 끈다. */
    fun savePreference(userId: String, kind: NotificationKind, channel: NotificationChannel, enabled: Boolean)

    /** 종류별 선택을 지우고 두 전체 끄기를 푼다. 수신거부 무효화 번호는 남긴다 — 되돌린 옛 링크가 다시 살아나지 않게. */
    fun reset(userId: String)

    /**
     * 광고성 정보 수신 동의를 [agreed] 로 바꾸고 동의·철회 일시를 [now] 로 적는다(APP-1392). 지금 값과 같으면(행이 없을 때 철회 포함)
     * 아무것도 쓰지 않고 false 다 — 이중 클릭·동시 요청에서도 실제로 바꾼 한 요청만 true 를 받는다.
     */
    fun changeMarketingConsent(userId: String, agreed: Boolean, now: Instant): Boolean

    /** 동의한 채 [agreedBefore] 이전에 동의한 사람 수. 2년 재확인 대상이다(APP-1392). */
    fun countMarketingConsentsAgreedBefore(agreedBefore: Instant): Long
}
