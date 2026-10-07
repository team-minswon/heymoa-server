package com.heymoa.auth.application

import java.time.Instant

/** 만료된 데스크톱 로그인 흐름의 적체를 읽는다. 구현은 infra 의 `DesktopAuthFlowJpaRepository` 다. */
interface DesktopAuthExpiredFlowPort {
    fun countExpired(now: Instant): Long

    fun oldestExpired(now: Instant): Instant?
}
