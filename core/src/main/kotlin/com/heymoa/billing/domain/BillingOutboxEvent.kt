package com.heymoa.billing.domain

/**
 * 결제가 아웃박스로 내보내는 이벤트(APP-1560). 결과 TX 가 의도를 같이 쓰고, 큐 소비자가 보내기 직전에 결제 행을 다시 읽어 메일을 만든다.
 * 행이 결과 TX 에 묶여 결과가 롤백되면 의도도 없고, 발송이 실패해도 결제 상태는 그대로다.
 */
enum class BillingOutboxEvent {
    /** 결제 시도 하나가 승인 확정돼 권한이 생겼다 — 결제자에게 결제 완료 메일. 집계 id 는 시도 id 다 */
    PAYMENT_COMPLETED_MAIL_REQUESTED,

    /** 환불 하나가 성공 확정됐다 — 결제자에게 환불 완료 메일. 집계 id 는 환불 id 다 */
    PAYMENT_REFUNDED_MAIL_REQUESTED,

    /** 결과 불명으로 「확인 중」을 본 첫 구매가 거절로 확정됐다 — 결제자에게 결제 미승인 메일. 집계 id 는 시도 id 다 */
    PAYMENT_NOT_APPROVED_MAIL_REQUESTED,

    /** 갱신 승인이 확정 거절돼 미납 유예가 시작됐다 — 그 공간 ADMIN 마다 결제 미승인·카드 재등록 안내 메일(APP-1623). 집계 id 는 갱신 cycle id 다 */
    PAYMENT_DECLINED_MAIL_REQUESTED,
}
