package com.heymoa.notification.domain

import com.heymoa.shared.domain.MailKind

/**
 * 정책 표의 한 줄(PRO-67). 종류마다 카테고리·성격·제공 채널·필수 여부·기본 켜짐 채널·메일 종류를 정한다.
 * 새 종류는 [NotificationKind] 에 한 줄을 더하면 되고 DB 제약은 건드리지 않는다 — 설정 행이 없으면 [defaultOn] 이라
 * 기존 사용자의 행을 백필하지 않는다.
 *
 * [settingOwner] 가 있으면 이 종류는 자기 설정 항목이 없고 그 종류의 선택을 따른다(자동 종료 안내 메일이 리마인더의 메일
 * 선택을 따르는 것처럼). 설정 화면에도 따로 나오지 않는다.
 */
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

    /** 「처리 필요」(목록에서 버튼으로 처리하는 것)와 「알려 줌」(읽으면 끝) 둘뿐이다. */
    enum class Nature { ACTION_REQUIRED, INFORMATIONAL }

    /** 사용자가 이 채널의 값을 바꿀 수 있는가. 필수·제공하지 않는 채널·다른 종류의 설정을 따르는 종류는 못 바꾼다. */
    fun isChangeable(channel: NotificationChannel): Boolean = !required && settingOwner == null && channel in channels

    /**
     * 유효 설정. 웹은 `필수 또는 (선택 그리고 mute_all 아님)`, 메일은 `필수 또는 (선택 그리고 mute_email 아님)` 이고, 제공하지 않는
     * 채널은 늘 받지 않는다. 두 전체 끄기는 채널별로 서로 독립이다 — [muteAll] 은 「인앱 알림 모두 끄기」라 웹만, [muteEmail] 은
     * 「메일 모두 끄기」라 메일만 가린다(APP-1353). 전체 끄기는 [choice] 를 지우지 않고 가리기만 한다.
     */
    fun receives(channel: NotificationChannel, choice: Boolean, muteAll: Boolean, muteEmail: Boolean): Boolean =
        channel in channels &&
            (required || (choice && if (channel == NotificationChannel.WEB) !muteAll else !muteEmail))

    companion object {
        /** 필수 종류. 설정과 관계없이 제공하는 채널로 늘 받는다. */
        fun required(
            category: Category,
            nature: Nature,
            channels: Set<NotificationChannel>,
            mailKind: MailKind? = null,
        ) = NotificationPolicy(category, nature, channels, required = true, defaultOn = channels, mailKind = mailKind)

        /**
         * 선택 종류의 기본값 규칙: **웹 켜짐·메일 꺼짐**. 이 규칙의 예외는 중지된 회의 메일(리마인더·자동 종료 안내)과 문의 답변이고
         * [NotificationKind] 에서 명시해 덮는다. 이미 나간 종류의 기본값은 바꾸지 않는다(행이 없는 사용자의 수신이 바뀐다).
         */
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
