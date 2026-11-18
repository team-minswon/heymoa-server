package com.heymoa.shared.infra

const val ANALYSIS_DISPATCH_EXECUTOR = "analysisDispatchExecutor"
const val OUTBOX_KICK_EXECUTOR = "outboxKickExecutor"
const val PRODUCT_EVENT_EXECUTOR = "productEventExecutor"
const val USER_EVENT_HINT_EXECUTOR = "userEventHintExecutor"
const val BILLING_EXECUTE_SCHEDULER = "billingExecuteScheduler"
const val BILLING_RECOVER_SCHEDULER = "billingRecoverScheduler"
const val BILLING_CHARGE_RECOVER_SCHEDULER = "billingChargeRecoverScheduler"
const val BILLING_RENEW_SCHEDULER = "billingRenewScheduler"
const val BILLING_WATCH_SCHEDULER = "billingWatchScheduler"

/** `TranscriptionLeaseScheduler` 의 기본 빈 이름과 겹치면 정의가 덮여 기동이 깨집니다. */
const val TRANSCRIPTION_LEASE_SCHEDULER = "transcriptionLeaseTaskScheduler"
