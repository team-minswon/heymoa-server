package com.heymoa.notification.domain

/**
 * 한 사용자의 알림 설정. [choices] 에는 사용자가 고른 (종류, 채널) 값만 있고, 없으면 정책 표의 기본값이다.
 * 두 전체 끄기 — [muteAll] 「인앱 알림 모두 끄기」(웹만)·[muteEmail] 「메일 모두 끄기」(메일만) — 는 채널별로 서로 독립이고,
 * [choices] 를 지우지 않고 가려서 풀면 이전 선택이 그대로 돌아온다. 저장 열 `mute_all` 의 이름은 하위 호환을 위해 그대로 둔다.
 * [unsubscribeTokenVersion] 은 수신거부 링크의 사용자별 무효화 번호다(APP-1311). 토큰의 번호와 다르면 그 링크를 거절한다.
 */
data class NotificationSettings(
    val muteAll: Boolean = false,
    val muteEmail: Boolean = false,
    val choices: Map<Pair<NotificationKind, NotificationChannel>, Boolean> = emptyMap(),
    val unsubscribeTokenVersion: Int = 0,
    /** 광고성 정보 수신 동의(APP-1392). [receives] 와 무관하고 전체 끄기도 가리지 않는다. */
    val marketingEmail: MarketingConsent = MarketingConsent(),
) {
    /** 사용자의 선택(전체 끄기 반영 전). 필수는 켜짐, 제공하지 않는 채널은 꺼짐, 설정을 공유하는 종류는 주인 종류의 선택이다. */
    fun choice(kind: NotificationKind, channel: NotificationChannel): Boolean {
        val policy = kind.policy
        if (channel !in policy.channels) return false
        if (policy.required) return true
        val owner = policy.settingOwner ?: kind
        return choices[owner to channel] ?: (channel in owner.policy.defaultOn)
    }

    /** 발송 직전 확인. 이 종류를 이 채널로 보내도 되는가. */
    fun receives(kind: NotificationKind, channel: NotificationChannel): Boolean =
        kind.policy.receives(channel, choice(kind, channel), muteAll, muteEmail)

    companion object {
        /** 설정 화면에 한 줄씩 나오는 종류. 다른 종류의 설정을 따르는 종류는 빠진다. */
        val items: List<NotificationKind> = NotificationKind.entries.filter { it.policy.settingOwner == null }
    }
}
