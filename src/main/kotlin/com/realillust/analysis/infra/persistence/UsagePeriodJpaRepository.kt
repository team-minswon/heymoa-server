package com.realillust.analysis.infra.persistence

import com.realillust.analysis.domain.UsagePeriod
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface UsagePeriodJpaRepository : JpaRepository<UsagePeriod, Long> {
    fun findByOrganizationIdAndPeriodStartAndPeriodEnd(
        organizationId: Long,
        periodStart: Instant,
        periodEnd: Instant,
    ): UsagePeriod?

    @Modifying
    @Query(
        value = """
            insert into usage_periods (
                organization_id,
                period_start,
                period_end,
                limit_count,
                used_count,
                reserved_count,
                created_at,
                updated_at
            )
            values (
                :organizationId,
                :periodStart,
                :periodEnd,
                :limitCount,
                0,
                0,
                now(),
                now()
            )
            on conflict (organization_id, period_start, period_end) do nothing
        """,
        nativeQuery = true,
    )
    fun insertIfAbsent(
        @Param("organizationId") organizationId: Long,
        @Param("periodStart") periodStart: Instant,
        @Param("periodEnd") periodEnd: Instant,
        @Param("limitCount") limitCount: Int,
    ): Int

    @Modifying
    @Query(
        value = """
            update usage_periods
            set reserved_count = reserved_count + :units,
                updated_at = now()
            where id = :usagePeriodId
              and used_count + reserved_count + :units <= limit_count
        """,
        nativeQuery = true,
    )
    fun reserve(@Param("usagePeriodId") usagePeriodId: Long, @Param("units") units: Int): Int

    @Modifying
    @Query(
        value = """
            update usage_periods
            set reserved_count = reserved_count - :units,
                used_count = used_count + :units,
                updated_at = now()
            where id = :usagePeriodId
              and reserved_count >= :units
        """,
        nativeQuery = true,
    )
    fun commitReserved(@Param("usagePeriodId") usagePeriodId: Long, @Param("units") units: Int): Int

    @Modifying
    @Query(
        value = """
            update usage_periods
            set reserved_count = reserved_count - :units,
                updated_at = now()
            where id = :usagePeriodId
              and reserved_count >= :units
        """,
        nativeQuery = true,
    )
    fun releaseReserved(@Param("usagePeriodId") usagePeriodId: Long, @Param("units") units: Int): Int
}
