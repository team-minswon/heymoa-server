package com.realillust.analysis.infra.persistence

import com.realillust.analysis.application.UsagePeriodRepository
import com.realillust.analysis.domain.UsagePeriod
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
class UsagePeriodRepositoryImpl(private val usagePeriodJpaRepository: UsagePeriodJpaRepository) :
    UsagePeriodRepository {
    override fun save(usagePeriod: UsagePeriod): UsagePeriod = usagePeriodJpaRepository.save(usagePeriod)

    @Transactional
    override fun insertIfAbsent(usagePeriod: UsagePeriod) {
        usagePeriodJpaRepository.insertIfAbsent(
            organizationId = usagePeriod.organizationId,
            periodStart = usagePeriod.periodStart,
            periodEnd = usagePeriod.periodEnd,
            limitCount = usagePeriod.limitCount,
        )
    }

    override fun findByOrganizationIdAndPeriod(
        organizationId: Long,
        periodStart: Instant,
        periodEnd: Instant,
    ): UsagePeriod? = usagePeriodJpaRepository.findByOrganizationIdAndPeriodStartAndPeriodEnd(
        organizationId,
        periodStart,
        periodEnd,
    )

    @Transactional
    override fun reserve(usagePeriodId: Long, units: Int): Boolean =
        usagePeriodJpaRepository.reserve(usagePeriodId, units) == 1

    @Transactional
    override fun commitReserved(usagePeriodId: Long, units: Int): Boolean =
        usagePeriodJpaRepository.commitReserved(usagePeriodId, units) == 1

    @Transactional
    override fun releaseReserved(usagePeriodId: Long, units: Int): Boolean =
        usagePeriodJpaRepository.releaseReserved(usagePeriodId, units) == 1
}
