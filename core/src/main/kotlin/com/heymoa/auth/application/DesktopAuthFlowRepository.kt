package com.heymoa.auth.application

import com.heymoa.auth.domain.DesktopAuthFlow

interface DesktopAuthFlowRepository {
    fun deleteExpired(now: java.time.Instant, batchSize: Int): Int
    fun save(flow: DesktopAuthFlow): DesktopAuthFlow
    fun findByTicketHashForUpdate(hash: String): DesktopAuthFlow?
    fun findByCodeHashForUpdate(hash: String): DesktopAuthFlow?
    fun findByProviderStateHashForUpdate(hash: String): DesktopAuthFlow?

    fun deleteByUserId(userId: String): Int
}
