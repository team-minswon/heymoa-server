package com.heymoa.notification.domain

import com.heymoa.notification.domain.NotificationChannel.EMAIL
import com.heymoa.notification.domain.NotificationChannel.WEB
import com.heymoa.notification.domain.NotificationPolicy.Category
import com.heymoa.notification.domain.NotificationPolicy.Nature
import com.heymoa.shared.domain.MailKind

/**
 * 알림 설정과 발송 직전 확인이 쓰는 종류와 그 정책 표(PRO-67). 알림 행의 종류([NotificationType])와 달리 메일만 나가는 종류도
 * 담는다. DB `notification_preferences.type` 에 이름으로 저장하고 CHECK 를 두지 않는다 — 표에서 빠진 이름의 행은 읽을 때 무시한다.
 */
enum class NotificationKind(val policy: NotificationPolicy) {
    WORKSPACE_INVITATION(
        NotificationPolicy.required(Category.WORKSPACE, Nature.ACTION_REQUIRED, setOf(WEB, EMAIL), MailKind.INVITATION),
    ),

    // 「검토할 결과가 준비되었습니다」. 웹만 있고 선택 종류 기본값(웹 켜짐)을 따른다(PRO-67 I22)
    ANALYSIS_READY(NotificationPolicy.optional(Category.MEETING, Nature.INFORMATIONAL, setOf(WEB))),

    // 기본값 규칙의 명시 예외: 앱을 떠난 사람에게 알리는 것이 목적이라 메일이 기본 켜짐이다
    MEETING_PAUSED_REMINDER(
        NotificationPolicy.optional(
            Category.MEETING,
            Nature.INFORMATIONAL,
            setOf(EMAIL),
            MailKind.PAUSED_MEETING_REMINDER,
        ).copy(defaultOn = setOf(EMAIL)),
    ),

    // 자동 종료 안내 메일은 리마인더와 한 설정 항목(「중지된 회의 메일」)이다. 수신거부도 그 항목을 끈다
    MEETING_AUTO_ENDED(
        NotificationPolicy.optional(
            Category.MEETING,
            Nature.INFORMATIONAL,
            setOf(EMAIL),
            MailKind.MEETING_AUTO_END_NOTICE,
        )
            .copy(defaultOn = setOf(EMAIL), settingOwner = MEETING_PAUSED_REMINDER),
    ),

    // 운영자가 문의에 답변을 등록했다(APP-1398). 기본값 규칙의 두 번째 명시 예외: 사용자가 먼저 물은 것의 답이라 메일도 기본 켜짐이다
    INQUIRY_ANSWERED(
        NotificationPolicy.optional(
            Category.SUPPORT,
            Nature.INFORMATIONAL,
            setOf(WEB, EMAIL),
            MailKind.INQUIRY_ANSWERED,
        )
            .copy(defaultOn = setOf(WEB, EMAIL)),
    ),

    // 갱신 결제가 확정 거절돼 구독이 끝났다(APP-1560). 돈과 이용 권한이 바뀐 사실이라 필수이고 메일은 아직 없다
    SUBSCRIPTION_ENDED_UNPAID(NotificationPolicy.required(Category.WORKSPACE, Nature.INFORMATIONAL, setOf(WEB))),

    // 유료 기간에 결제자가 떠나거나 강등돼 다음 청구가 멈췄다(APP-1588). 카드를 다시 등록해야 이어지므로 필수이고 메일은 아직 없다
    SUBSCRIPTION_BILLING_STOPPED(NotificationPolicy.required(Category.WORKSPACE, Nature.INFORMATIONAL, setOf(WEB))),

    // 갱신 결제가 확정 거절돼 미납 유예가 시작됐다(APP-1623). 유예 끝까지 카드를 다시 등록해야 이어지므로 필수이고 메일도 간다
    SUBSCRIPTION_PAYMENT_DECLINED(
        NotificationPolicy.required(
            Category.WORKSPACE,
            Nature.INFORMATIONAL,
            setOf(WEB, EMAIL),
            MailKind.PAYMENT_DECLINED,
        ),
    ),
}
