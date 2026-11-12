package com.heymoa.billing.infra.persistence

import com.heymoa.billing.application.RecordingUsageRepository
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.UsagePeriod
import com.heymoa.billing.domain.UsageSession
import io.hypersistence.tsid.TSID
import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.findByIdOrNull
import org.springframework.data.repository.query.Param
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp

interface UsagePeriodJpaRepository : JpaRepository<UsagePeriodEntity, String> {
    fun findByGrantId(grantId: String): UsagePeriodEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from UsagePeriodEntity p where p.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): UsagePeriodEntity?
}

interface UsageSessionJpaRepository : JpaRepository<UsageSessionEntity, String> {
    @Query("select s.usagePeriodId from UsageSessionEntity s where s.sessionId = :sessionId")
    fun findUsagePeriodIdBySessionId(@Param("sessionId") sessionId: String): String?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from UsageSessionEntity s where s.sessionId = :sessionId")
    fun findByIdForUpdate(@Param("sessionId") sessionId: String): UsageSessionEntity?
}

/**
 * 녹음 사용량 저장소. 처음 행(FREE 지급·기간 잔고)은 `ON CONFLICT DO NOTHING` 네이티브로 넣는다 — 동시에 둘이 넣어도 예외 없이 하나이고,
 * 진 쪽의 트랜잭션이 위반으로 깨지지 않는다. 저장은 그 자리에서 flush 한다(결제 저장소 공통 규약).
 */
@Repository
class RecordingUsageRepositoryImpl(
    private val periods: UsagePeriodJpaRepository,
    private val sessions: UsageSessionJpaRepository,
    private val jdbcTemplate: JdbcTemplate,
    private val entityManager: EntityManager,
) : RecordingUsageRepository {
    override fun insertFreeGrantIfAbsent(grant: EntitlementGrant): EntitlementGrant {
        jdbcTemplate.update(
            """
            insert into billing_entitlement_grants (
                id, subscription_id, source_kind, source_key, source_payment_attempt_id, starts_at, ends_at,
                status, revoked_at, recording_allowance_ms, policy_version, created_at, updated_at
            )
            values (?, ?, ?, ?, null, ?::timestamptz, ?::timestamptz, 'ACTIVE', null, ?, ?, now(), now())
            on conflict (subscription_id, source_kind, source_key) do nothing
            """.trimIndent(),
            TSID.Factory.getTsid().toString(),
            grant.subscriptionId,
            grant.sourceKind.name,
            grant.sourceKey,
            Timestamp.from(grant.startsAt),
            grant.endsAt?.let(Timestamp::from),
            grant.recordingAllowanceMs,
            grant.policyVersion,
        )
        return entityManager.createQuery(
            "select g from EntitlementGrantEntity g where g.subscriptionId = :subscriptionId " +
                "and g.sourceKind = :sourceKind and g.sourceKey = :sourceKey",
            EntitlementGrantEntity::class.java,
        )
            .setParameter("subscriptionId", grant.subscriptionId)
            .setParameter("sourceKind", grant.sourceKind)
            .setParameter("sourceKey", grant.sourceKey)
            .singleResult
            .toDomain()
    }

    override fun openPeriodIfAbsent(period: UsagePeriod): UsagePeriod {
        jdbcTemplate.update(
            """
            insert into billing_usage_periods (
                id, subscription_id, grant_id, allowance_samples, used_samples, created_at, updated_at
            )
            values (?, ?, ?, ?::bigint, 0, now(), now())
            on conflict (grant_id) do nothing
            """.trimIndent(),
            TSID.Factory.getTsid().toString(),
            period.subscriptionId,
            period.grantId,
            period.allowanceSamples,
        )
        return requireNotNull(periods.findByGrantId(period.grantId)).toDomain()
    }

    override fun findPeriodByGrantId(grantId: String): UsagePeriod? = periods.findByGrantId(grantId)?.toDomain()

    override fun findPeriodByIdForUpdate(id: String): UsagePeriod? = periods.findByIdForUpdate(id)?.toDomain()

    override fun sumUsedSamplesOfPaidPeriod(subscriptionId: String, period: BillingPeriod): Long = requireNotNull(
        jdbcTemplate.queryForObject(
            """
            select coalesce(sum(p.used_samples), 0) from billing_usage_periods p
            join billing_entitlement_grants g on g.id = p.grant_id
            where g.subscription_id = ? and g.source_kind in ('PAID', 'RENEWAL_PENDING')
              and g.starts_at = ? and g.ends_at = ?
            """.trimIndent(),
            Long::class.java,
            subscriptionId,
            Timestamp.from(period.start),
            Timestamp.from(period.end),
        ),
    )

    override fun savePeriod(period: UsagePeriod): UsagePeriod {
        val id = requireNotNull(period.id) { "기간 잔고는 openPeriodIfAbsent 로만 만듭니다" }
        val entity = requireNotNull(periods.findByIdOrNull(id)) { "저장된 행이 없습니다: id=$id" }
        entity.reflect(period)
        return periods.saveAndFlush(entity).toDomain()
    }

    override fun findUsagePeriodIdOfSession(sessionId: String): String? =
        sessions.findUsagePeriodIdBySessionId(sessionId)

    override fun findSessionForUpdate(sessionId: String): UsageSession? =
        sessions.findByIdForUpdate(sessionId)?.toDomain()

    override fun saveSession(session: UsageSession): UsageSession {
        val entity = sessions.findByIdOrNull(session.sessionId)?.also { it.reflect(session) }
            ?: UsageSessionEntity.from(session)
        return sessions.saveAndFlush(entity).toDomain()
    }

    // 열린 세션은 노트당 하나(uk_transcription_sessions_note_open 부분 인덱스)라 전 공간을 합쳐도 동시 녹음 수만큼이다
    override fun countOpenRecordingsByWorkspaceId(workspaceId: String): Long = requireNotNull(
        jdbcTemplate.queryForObject(
            """
            select count(*) from transcription_sessions s
            join notes n on n.id = s.note_id
            join projects p on p.id = n.project_id
            where p.workspace_id = ? and s.status in ('READY', 'ACTIVE')
            """.trimIndent(),
            Long::class.java,
            workspaceId,
        ),
    )
}
