package com.heymoa.notification.domain

/** 알림 행의 종류(목록에 나오는 것). 메일만 나가는 종류는 정책 표 [NotificationKind] 에만 있다. */
enum class NotificationType {
    WORKSPACE_INVITATION,

    /** 회의 분석이 검토할 수 있게 됐다(PRO-67 I22). 생산은 DB 운영 플래그 `analysis_ready_produce` 뒤에 있다 */
    ANALYSIS_READY,

    /** 운영자가 문의에 답변을 등록했다(APP-1398). `payload.feedbackId` 로 「내 문의」의 그 항목을 연다 */
    INQUIRY_ANSWERED,

    /** 갱신 결제가 확정 거절돼 구독이 끝났다(APP-1560). `payload.workspaceId` 로 그 공간의 요금제 탭을 연다 */
    SUBSCRIPTION_ENDED_UNPAID,

    /** 유료 기간에 결제자가 떠나거나 강등돼 다음 청구가 멈췄다(APP-1588). `payload.workspaceId` 로 그 공간의 요금제 탭을 연다 */
    SUBSCRIPTION_BILLING_STOPPED,

    /** 갱신 결제가 확정 거절돼 미납 유예가 시작됐다(APP-1623). `payload.workspaceId` 로 그 공간의 요금제 탭을 연다 */
    SUBSCRIPTION_PAYMENT_DECLINED,
}
