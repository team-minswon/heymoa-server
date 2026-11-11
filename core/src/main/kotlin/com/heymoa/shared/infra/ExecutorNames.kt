package com.heymoa.shared.infra

/** 실행기·스케줄러 빈 이름. application 이 `@Async`·주입 한정자로 읽으므로 설정을 선언한 infra 밖에 둔다. */
const val ANALYSIS_DISPATCH_EXECUTOR = "analysisDispatchExecutor"
const val OUTBOX_KICK_EXECUTOR = "outboxKickExecutor"
const val PRODUCT_EVENT_EXECUTOR = "productEventExecutor"
const val USER_EVENT_HINT_EXECUTOR = "userEventHintExecutor"
const val BILLING_EXECUTE_SCHEDULER = "billingExecuteScheduler"
const val BILLING_RECOVER_SCHEDULER = "billingRecoverScheduler"
const val BILLING_SWEEP_SCHEDULER = "billingSweepScheduler"
const val BILLING_RENEW_SCHEDULER = "billingRenewScheduler"
