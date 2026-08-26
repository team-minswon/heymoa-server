package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.domain.ContextClassificationRun
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface ContextClassificationRunJpaRepository : JpaRepository<ContextClassificationRun, String> {
    fun findByRunKey(runKey: String): ContextClassificationRun?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ContextClassificationRun r where r.runKey = :runKey")
    fun findByRunKeyForUpdate(runKey: String): ContextClassificationRun?
}
