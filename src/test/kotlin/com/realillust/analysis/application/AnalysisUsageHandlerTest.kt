package com.realillust.analysis.application

import com.realillust.analysis.application.dto.UsageReservationGrant
import com.realillust.analysis.application.exception.QuotaExceededException
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.analysis.domain.AnalysisUsageReservation
import com.realillust.analysis.domain.AnalysisUsageReservationStatus
import com.realillust.analysis.domain.UsagePeriod
import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.ApiKeyService
import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.application.OrganizationMemberRepository
import com.realillust.organization.application.OrganizationRepository
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationEntitlement
import com.realillust.organization.domain.OrganizationMember
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AnalysisUsageHandlerTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
    private val analysisRepository: AnalysisRepository,
    private val usagePeriodRepository: UsagePeriodRepository,
    private val reservationRepository: AnalysisUsageReservationRepository,
    private val analysisUsageHandler: AnalysisUsageHandler,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) : AbstractIntegrationTest() {

    @Test
    fun `quota가 99 used reserved 상태이면 1개 reserve는 성공한다`() {
        val fixture = createFixture("usage-99@example.com", "org_usage99")
        val usagePeriod = saveUsagePeriod(fixture.organization.id, usedCount = 99, reservedCount = 0)

        val grant = analysisUsageHandler.reserveCapacity(fixture.organization.id)

        val updated = currentUsagePeriod(fixture.organization.id)
        assertThat(grant.usagePeriodId).isEqualTo(usagePeriod.id)
        assertThat(updated?.reservedCount).isEqualTo(1)
        assertThat(updated?.usedCount).isEqualTo(99)
    }

    @Test
    fun `quota가 100에 도달하면 다음 reserve는 402 quota exceeded로 실패한다`() {
        val fixture = createFixture("usage-full@example.com", "org_usagefull")
        saveUsagePeriod(fixture.organization.id, usedCount = 100, reservedCount = 0)

        assertThrows<QuotaExceededException> {
            analysisUsageHandler.reserveCapacity(fixture.organization.id)
        }
    }

    @Test
    fun `동시에 여러 reserve가 들어와도 limit count를 초과하지 않는다`() {
        val fixture = createFixture("usage-concurrent@example.com", "org_usageconcurrent")
        val successCount = AtomicInteger(0)
        val failureCount = AtomicInteger(0)
        val executor = Executors.newFixedThreadPool(16)

        repeat(150) {
            executor.submit {
                try {
                    analysisUsageHandler.reserveCapacity(fixture.organization.id)
                    successCount.incrementAndGet()
                } catch (e: QuotaExceededException) {
                    failureCount.incrementAndGet()
                }
            }
        }

        executor.shutdown()
        assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).isTrue()

        val usagePeriod = currentUsagePeriod(fixture.organization.id)
        assertThat(successCount.get()).isEqualTo(100)
        assertThat(failureCount.get()).isEqualTo(50)
        assertThat(usagePeriod?.reservedCount).isEqualTo(100)
        assertThat(usagePeriod?.usedCount).isEqualTo(0)
    }

    @Test
    fun `reserve 성공 후 reservation 생성 시 reserved count가 유지된다`() {
        val fixture = createFixture("usage-reserve@example.com", "org_usagereserve")
        val analysis = saveAnalysis(fixture)

        val grant = analysisUsageHandler.reserveCapacity(fixture.organization.id)
        val reservation = analysisUsageHandler.createReservation(grant, analysis.id)

        val usagePeriod = currentUsagePeriod(fixture.organization.id)
        assertThat(reservation.status).isEqualTo(AnalysisUsageReservationStatus.RESERVED)
        assertThat(reservation.usagePeriodId).isEqualTo(usagePeriod?.id)
        assertThat(usagePeriod?.reservedCount).isEqualTo(1)
        assertThat(usagePeriod?.usedCount).isEqualTo(0)
    }

    @Test
    fun `commit은 reserved count를 감소시키고 used count를 증가시킨다`() {
        val fixture = createFixture("usage-commit@example.com", "org_usagecommit")
        val reservation = saveReservedReservation(fixture)

        val changed = analysisUsageHandler.commit(reservation.analysisId)

        val usagePeriod = currentUsagePeriod(fixture.organization.id)
        val updatedReservation = reservationRepository.findByAnalysisId(reservation.analysisId)
        assertThat(changed).isTrue()
        assertThat(usagePeriod?.reservedCount).isEqualTo(0)
        assertThat(usagePeriod?.usedCount).isEqualTo(1)
        assertThat(updatedReservation?.status).isEqualTo(AnalysisUsageReservationStatus.COMMITTED)
    }

    @Test
    fun `release는 reserved count만 감소시킨다`() {
        val fixture = createFixture("usage-release@example.com", "org_usagerelease")
        val reservation = saveReservedReservation(fixture)

        val changed = analysisUsageHandler.release(reservation.analysisId)

        val usagePeriod = currentUsagePeriod(fixture.organization.id)
        val updatedReservation = reservationRepository.findByAnalysisId(reservation.analysisId)
        assertThat(changed).isTrue()
        assertThat(usagePeriod?.reservedCount).isEqualTo(0)
        assertThat(usagePeriod?.usedCount).isEqualTo(0)
        assertThat(updatedReservation?.status).isEqualTo(AnalysisUsageReservationStatus.RELEASED)
    }

    @Test
    fun `expire는 reserved count만 감소시킨다`() {
        val fixture = createFixture("usage-expire@example.com", "org_usageexpire")
        val reservation = saveReservedReservation(fixture)

        val changed = analysisUsageHandler.expire(reservation.analysisId)

        val usagePeriod = currentUsagePeriod(fixture.organization.id)
        val updatedReservation = reservationRepository.findByAnalysisId(reservation.analysisId)
        assertThat(changed).isTrue()
        assertThat(usagePeriod?.reservedCount).isEqualTo(0)
        assertThat(usagePeriod?.usedCount).isEqualTo(0)
        assertThat(updatedReservation?.status).isEqualTo(AnalysisUsageReservationStatus.EXPIRED)
    }

    @Test
    fun `terminal reservation을 중복 처리해도 counter가 다시 감소하지 않는다`() {
        val fixture = createFixture("usage-idempotent@example.com", "org_usageidempotent")
        val committed = saveReservedReservation(fixture)
        val released = saveReservedReservation(fixture)
        val expired = saveReservedReservation(fixture)

        analysisUsageHandler.commit(committed.analysisId)
        analysisUsageHandler.release(released.analysisId)
        analysisUsageHandler.expire(expired.analysisId)

        assertThat(analysisUsageHandler.commit(committed.analysisId)).isFalse()
        assertThat(analysisUsageHandler.release(released.analysisId)).isFalse()
        assertThat(analysisUsageHandler.expire(expired.analysisId)).isFalse()

        val usagePeriod = currentUsagePeriod(fixture.organization.id)
        assertThat(usagePeriod?.reservedCount).isEqualTo(0)
        assertThat(usagePeriod?.usedCount).isEqualTo(1)
    }

    @Test
    fun `cleanup은 stale reserved reservation을 expired로 변경하고 counter를 보정한다`() {
        val fixture = createFixture("usage-cleanup@example.com", "org_usagecleanup")
        val reservation = saveReservedReservation(fixture, expiresAt = Instant.now(clock).minusSeconds(1))

        val expiredCount = analysisUsageHandler.expireStaleReservations(100)

        val usagePeriod = currentUsagePeriod(fixture.organization.id)
        val updatedReservation = reservationRepository.findByAnalysisId(reservation.analysisId)
        assertThat(expiredCount).isEqualTo(1)
        assertThat(usagePeriod?.reservedCount).isEqualTo(0)
        assertThat(updatedReservation?.status).isEqualTo(AnalysisUsageReservationStatus.EXPIRED)
    }

    private fun saveReservedReservation(
        fixture: Fixture,
        expiresAt: Instant = Instant.now(clock).plusSeconds(600),
    ): AnalysisUsageReservation {
        val usagePeriod = currentUsagePeriod(fixture.organization.id)
            ?: saveUsagePeriod(fixture.organization.id, usedCount = 0, reservedCount = 0)
        check(usagePeriodRepository.reserve(usagePeriod.id, 1))
        val analysis = saveAnalysis(fixture)
        return reservationRepository.save(
            AnalysisUsageReservation(
                analysisId = analysis.id,
                usagePeriodId = usagePeriod.id,
                organizationId = fixture.organization.id,
                units = 1,
                status = AnalysisUsageReservationStatus.RESERVED,
                reservedAt = Instant.now(clock),
                expiresAt = expiresAt,
            ),
        )
    }

    private fun saveAnalysis(fixture: Fixture): Analysis = analysisRepository.save(
        Analysis(
            publicId = UUID.randomUUID(),
            organizationId = fixture.organization.id,
            apiKeyId = fixture.apiKeyId,
            source = AnalysisSource.API,
            status = AnalysisStatus.RECEIVED,
            requestPayload = objectMapper.readTree("""{"input":{"kind":"test"}}"""),
        ),
    )

    private fun saveUsagePeriod(organizationId: Long, usedCount: Int, reservedCount: Int): UsagePeriod =
        usagePeriodRepository.save(
            UsagePeriod(
                organizationId = organizationId,
                periodStart = currentPeriodStart(),
                periodEnd = currentPeriodEnd(),
                limitCount = 100,
                usedCount = usedCount,
                reservedCount = reservedCount,
            ),
        )

    private fun currentUsagePeriod(organizationId: Long): UsagePeriod? =
        usagePeriodRepository.findByOrganizationIdAndPeriod(
            organizationId = organizationId,
            periodStart = currentPeriodStart(),
            periodEnd = currentPeriodEnd(),
        )

    private fun currentPeriodStart(): Instant = YearMonth.now(clock).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)

    private fun currentPeriodEnd(): Instant =
        YearMonth.now(clock).plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)

    private fun createFixture(email: String, organizationPublicId: String): Fixture {
        val user = userRepository.save(User(name = "Usage User", email = email, emailVerified = true, image = null))
        val organization = organizationRepository.save(
            Organization(publicId = organizationPublicId, name = "$organizationPublicId organization"),
        )
        organizationMemberRepository.save(
            OrganizationMember(
                organizationId = organization.id,
                userId = user.id,
                role = OrganizationRole.OWNER,
            ),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE),
        )
        val createdKey = apiKeyService.createApiKey(user.id, organization.publicId, "Usage key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        return Fixture(organization = organization, apiKeyId = apiKey.id)
    }

    data class Fixture(val organization: Organization, val apiKeyId: Long)
}
