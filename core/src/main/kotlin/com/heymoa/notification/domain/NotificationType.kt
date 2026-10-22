package com.heymoa.notification.domain

/** 알림 행의 종류(목록에 나오는 것). 메일만 나가는 종류는 정책 표 [NotificationKind] 에만 있다. */
enum class NotificationType {
    WORKSPACE_INVITATION,

    /** 회의 분석이 검토할 수 있게 됐다(PRO-67 I22). 생산은 DB 운영 플래그 `analysis_ready_produce` 뒤에 있다 */
    ANALYSIS_READY,
}
