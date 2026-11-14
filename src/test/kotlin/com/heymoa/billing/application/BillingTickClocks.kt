package com.heymoa.billing.application

import java.time.Clock
import java.time.Duration
import java.time.Instant

/*
 * 시험이 리스·기한·기간 끝을 앞당겨 보려고 tick 을 [now] 로 옮긴 시계로 돌린다. 시계는 그 뒤에도 흐른다.
 * 생산 tick 은 Clock 만 받는다 — 시각을 옮기는 일은 시험의 몫이다.
 */
fun shiftedTo(now: Instant): Clock = Clock.offset(Clock.systemUTC(), Duration.between(Instant.now(), now))

operator fun RunBillingTickService.invoke(now: Instant): Int = invoke(shiftedTo(now))

operator fun RecoverBillingTickService.invoke(now: Instant): Int = invoke(shiftedTo(now))

operator fun RunBillingRenewalTickService.invoke(now: Instant): Int = invoke(shiftedTo(now))

operator fun RunBillingWatchTickService.invoke(now: Instant): Boolean = invoke(shiftedTo(now))

operator fun RunTransactionCollectionTickService.invoke(now: Instant): Int = invoke(shiftedTo(now))
