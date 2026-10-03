package com.heymoa.project.application

import com.heymoa.common.infra.persistence.DbConstraint
import com.heymoa.common.infra.persistence.DbConstraint.Companion.violates
import org.slf4j.Logger
import org.springframework.dao.ConcurrencyFailureException
import org.springframework.dao.DataIntegrityViolationException
import java.time.Duration
import java.util.concurrent.ThreadLocalRandom

/**
 * 같은 프로젝트의 분석 접수가 경합하면 [attempts] 번까지 다시 시도한다. 접수 Handler 는 REQUIRES_NEW 라 재시도가 새
 * 트랜잭션이고 새 스냅샷이다. 시도 사이에 [backoff] 의 절반에서 [backoff] 사이를 무작위로 쉬어 같은 순간에 부딪힌 접수들이
 * 다시 같은 순간에 오지 않게 한다.
 *
 * 한 프로젝트에 요청이 몰리면(할 일을 연달아 완료하는 버스트) 두 번째 시도도 다른 접수와 겹친다. 상한까지 풀리지 않으면
 * 마지막 예외를 그대로 올리고, 부른 쪽이 로그 수준을 정한다. 최초 저장 경합(기본 키 중복)은 한 번만 다시 시도한다 — 같은
 * 요청 ID 를 먼저 저장한 쪽이 있다는 뜻이라 두 번째 시도에서 그 본문을 읽으면 끝난다. 두 종류의 실패가 섞여도 [capture] 를
 * 부르는 전체 횟수는 [attempts] 를 넘지 않는다.
 */
fun <T> retryOnCaptureRace(
    log: Logger,
    purpose: String,
    projectId: String,
    attempts: Int,
    backoff: Duration,
    capture: () -> T,
): T {
    var tries = 0
    var firstSaveRetried = false
    while (true) {
        try {
            return capture()
        } catch (error: ConcurrencyFailureException) {
            if (++tries >= attempts) throw error
            log.warn(
                "프로젝트 분석 접수 경합 재시도: projectId={}, purpose={}, attempt={}, exception={}",
                projectId,
                purpose,
                tries,
                error.javaClass.simpleName,
            )
            if (!pauseBeforeRetry(backoff)) throw error
        } catch (error: DataIntegrityViolationException) {
            if (firstSaveRetried ||
                !error.violates(DbConstraint.PROJECT_ANALYSIS_REQUEST_PK, DbConstraint.PROJECT_CONCEPT_SUMMARY_PK)
            ) {
                throw error
            }
            if (++tries >= attempts) throw error
            firstSaveRetried = true
            log.warn(
                "프로젝트 분석 최초 저장 경합 재시도: projectId={}, purpose={}, attempt={}, exception={}",
                projectId,
                purpose,
                tries,
                error.javaClass.simpleName,
            )
        }
    }
}

/** 쉬는 동안 인터럽트되면 표시를 되살리고 거짓을 돌려준다. 부른 쪽은 더 시도하지 않는다. */
private fun pauseBeforeRetry(backoff: Duration): Boolean {
    val millis = backoff.toMillis()
    if (millis <= 0) return true
    val pause = if (millis < 2) millis else ThreadLocalRandom.current().nextLong(millis / 2, millis)
    return try {
        Thread.sleep(pause)
        true
    } catch (interrupted: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }
}
