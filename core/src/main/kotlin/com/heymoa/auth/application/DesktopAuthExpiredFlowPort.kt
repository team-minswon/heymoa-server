package com.heymoa.auth.application

import java.time.Instant

interface DesktopAuthExpiredFlowPort {
    fun countExpired(now: Instant): Long

    fun oldestExpired(now: Instant): Instant?
}
