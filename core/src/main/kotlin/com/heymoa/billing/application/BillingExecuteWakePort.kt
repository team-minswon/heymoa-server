package com.heymoa.billing.application

/** 실행 tick 을 한 번 더 돌리는 지름길입니다. 깨우기를 잃어도 다음 tick 이 보내므로 부르는 쪽을 막지 않고 던지지 않습니다. */
interface BillingExecuteWakePort {
    fun wake()
}
