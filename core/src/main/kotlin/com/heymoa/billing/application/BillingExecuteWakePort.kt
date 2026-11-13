package com.heymoa.billing.application

/**
 * 실행 tick 을 정해진 간격을 기다리지 않고 한 번 더 돌린다(첫 구매 카드 제출 직후). **실행 tick 이 정본이고 이것은 지름길이다** — 깨우기를
 * 잃어도(풀 거절, 프로세스 종료) 시도가 PENDING 으로 남아 다음 tick 이 보낸다. 부르는 쪽을 막지 않고 실패를 던지지 않는다.
 */
interface BillingExecuteWakePort {
    fun wake()
}
