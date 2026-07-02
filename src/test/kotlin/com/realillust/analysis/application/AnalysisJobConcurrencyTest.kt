package com.realillust.analysis.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.ninjasquad.springmockk.MockkBean
import com.realillust.analysis.application.dto.ImageAnalysisWorkerResponse
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisJob
import com.realillust.analysis.domain.AnalysisJobStatus
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.analysis.domain.AnalysisUsageReservation
import com.realillust.analysis.domain.AnalysisUsageReservationStatus
import com.realillust.analysis.domain.UsagePeriod
import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.CreateApiKeyService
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
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.*
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AnalysisJobConcurrencyTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val analysisRepository: AnalysisRepository,
    private val analysisJobRepository: AnalysisJobRepository,
    private val usagePeriodRepository: UsagePeriodRepository,
    private val reservationRepository: AnalysisUsageReservationRepository,
    private val analysisJobHandler: AnalysisJobHandler,
) : AbstractIntegrationTest() {

    @MockkBean
    private lateinit var workerClient: ImageAnalysisWorkerClient

    @Test
    fun `동시에 여러 스레드가 작업을 처리하려고 해도 중복 할당되지 않는다`() {
        val user = userRepository.save(
            User(name = "Concurrency User", email = "concurrency@example.com", emailVerified = true, image = null),
        )
        val organization = organizationRepository.save(
            Organization(publicId = "org_concurrency", name = "concurrency organization"),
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
        val createdKey = createApiKeyService(user.id, organization.publicId, "Concurrency key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))

        val usagePeriod = usagePeriodRepository.save(
            UsagePeriod(
                organizationId = organization.id,
                periodStart = YearMonth.now().atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC),
                periodEnd = YearMonth.now().plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC),
                limitCount = 100,
                usedCount = 0,
                reservedCount = 0,
            ),
        )

        val jobsCount = 10
        val savedAnalysisIds = mutableListOf<Long>()

        for (i in 1..jobsCount) {
            val analysis = analysisRepository.save(
                Analysis(
                    publicId = UUID.randomUUID(),
                    organizationId = organization.id,
                    apiKeyId = apiKey.id,
                    source = AnalysisSource.API,
                    status = AnalysisStatus.RECEIVED,
                    requestPayload = ObjectMapper().readTree("""{"input":{"kind":"test-$i"}}"""),
                ),
            )
            analysisJobRepository.save(
                AnalysisJob(
                    analysisId = analysis.id,
                    status = AnalysisJobStatus.AVAILABLE,
                    attempts = 0,
                    availableAt = Instant.now(),
                ),
            )

            // Usage Reservation 생성 및 수량 예약
            usagePeriodRepository.reserve(usagePeriod.id, 1)
            reservationRepository.save(
                AnalysisUsageReservation(
                    analysisId = analysis.id,
                    usagePeriodId = usagePeriod.id,
                    organizationId = organization.id,
                    units = 1,
                    status = AnalysisUsageReservationStatus.RESERVED,
                    reservedAt = Instant.now(),
                    expiresAt = Instant.now().plusSeconds(600),
                ),
            )

            savedAnalysisIds.add(analysis.id)
        }

        val callCount = AtomicInteger(0)
        every { workerClient.analyze(any()) } answers {
            Thread.sleep(100)
            callCount.incrementAndGet()
            ImageAnalysisWorkerResponse()
        }

        val threadCount = 16
        val executor = Executors.newFixedThreadPool(threadCount)

        repeat(50) {
            executor.submit {
                try {
                    analysisJobHandler.processDueJobs(1)
                } catch (e: Exception) {
                    println("Error in processing job: ${e.message}")
                }
            }
        }

        executor.shutdown()
        assertThat(executor.awaitTermination(15, TimeUnit.SECONDS)).isTrue()

        // 락이 정상 작동하므로 10번만 정확히 실행되어야 함
        assertThat(callCount.get()).isEqualTo(jobsCount)

        savedAnalysisIds.forEach { analysisId ->
            val analysis = analysisRepository.findById(analysisId)
            assertThat(analysis?.status).isEqualTo(AnalysisStatus.SUCCEEDED)
        }
    }
}
