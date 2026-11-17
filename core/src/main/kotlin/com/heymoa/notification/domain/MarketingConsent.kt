package com.heymoa.notification.domain

import java.time.Instant

data class MarketingConsent(val agreed: Boolean = false, val changedAt: Instant? = null)
