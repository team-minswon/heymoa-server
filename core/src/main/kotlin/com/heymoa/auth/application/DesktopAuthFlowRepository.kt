package com.heymoa.auth.application

import com.heymoa.auth.domain.DesktopAuthFlow

interface DesktopAuthFlowRepository {
    fun deleteExpired(now: java.time.Instant, batchSize: Int): Int
    fun save(flow: DesktopAuthFlow): DesktopAuthFlow
    fun findByTicketHashForUpdate(hash: String): DesktopAuthFlow?
    fun findByCodeHashForUpdate(hash: String): DesktopAuthFlow?
    fun findByProviderStateHashForUpdate(hash: String): DesktopAuthFlow?

    /** 그 사용자의 데스크톱 인증 흐름을 모두 지운다(탈퇴, APP-1378). 진행 중인 교환은 흐름을 못 찾아 끝난다. */
    fun deleteByUserId(userId: String): Int
}
