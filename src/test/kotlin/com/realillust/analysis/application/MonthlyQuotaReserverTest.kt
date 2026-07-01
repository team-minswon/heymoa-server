package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import com.realillust.analysis.application.dto.UsageReservationGrant
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

class MonthlyQuotaReserverTest :
    DescribeSpec({
        describe("월별 쿼터 예약") {
            it("analysisUsageHandler에 조직 ID를 전달하고 UsageReservationGrant를 반환한다") {
                val analysisUsageHandler = mockk<AnalysisUsageHandler>()
                val reserver = MonthlyQuotaReserver(analysisUsageHandler)

                val grant = UsageReservationGrant(organizationId = 42L, usagePeriodId = 1L, units = 1)
                val context = AnalysisAdmissionContext(
                    organizationId = 42L,
                    apiKeyId = 1L,
                    requestPayload = mockk(),
                )
                every { analysisUsageHandler.reserveCapacity(42L) } returns grant

                val result = reserver.reserve(context)

                result shouldBe grant
                verify(exactly = 1) { analysisUsageHandler.reserveCapacity(42L) }
            }
        }
    })
