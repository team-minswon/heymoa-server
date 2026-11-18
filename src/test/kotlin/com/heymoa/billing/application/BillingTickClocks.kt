package com.heymoa.billing.application

import java.time.Clock
import java.time.Duration
import java.time.Instant

fun shiftedTo(now: Instant): Clock = Clock.offset(Clock.systemUTC(), Duration.between(Instant.now(), now))

operator fun RunBillingTickService.invoke(now: Instant): Int = invoke(shiftedTo(now))

operator fun RecoverBillingTickService.invoke(now: Instant): Int = invoke(shiftedTo(now))

operator fun RecoverBillingChargeTickService.invoke(now: Instant): Int = invoke(shiftedTo(now))

operator fun RunBillingRenewalTickService.invoke(now: Instant): Int = invoke(shiftedTo(now))

operator fun RunBillingWatchTickService.invoke(now: Instant): Boolean = invoke(shiftedTo(now))

operator fun RunTransactionCollectionTickService.invoke(now: Instant): Int = invoke(shiftedTo(now))
