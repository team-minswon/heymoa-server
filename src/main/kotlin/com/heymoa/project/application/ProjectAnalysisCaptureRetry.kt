package com.heymoa.project.application

import com.heymoa.common.infra.persistence.DbConstraint
import com.heymoa.common.infra.persistence.DbConstraint.Companion.violates
import org.slf4j.Logger
import org.springframework.dao.ConcurrencyFailureException
import org.springframework.dao.DataIntegrityViolationException

/**
 * 같은 프로젝트의 분석 접수가 경합하면 한 번 다시 시도한다. 접수 Handler 는 REQUIRES_NEW 라 재시도가 새 트랜잭션이다.
 * 두 번째도 실패하면 그대로 올린다 — 경합이 아니라 다른 문제다.
 */
inline fun <T> retryOnCaptureRace(log: Logger, purpose: String, projectId: String, capture: () -> T): T = try {
    capture()
} catch (error: ConcurrencyFailureException) {
    log.warn("프로젝트 {} 접수 경합 재시도: projectId={}, reason={}", purpose, projectId, error.javaClass.simpleName)
    capture()
} catch (error: DataIntegrityViolationException) {
    if (!error.violates(DbConstraint.PROJECT_ANALYSIS_REQUEST_PK, DbConstraint.PROJECT_CONCEPT_SUMMARY_PK)) throw error
    log.warn("프로젝트 {} 최초 저장 경합 재시도: projectId={}", purpose, projectId)
    capture()
}
