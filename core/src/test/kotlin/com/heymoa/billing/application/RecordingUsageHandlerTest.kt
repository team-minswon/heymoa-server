package com.heymoa.billing.application

import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.infra.BillingProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.confirmVerified
import io.mockk.mockk

class RecordingUsageHandlerTest :
    DescribeSpec({
        it("집행 목록이 비면(운영 기본) 프로젝트를 조회하지 않고 집행 대상이 아니다") {
            val projects = mockk<ProjectReader>()
            val handler = RecordingUsageHandler(
                mockk(),
                mockk(),
                mockk(),
                mockk(),
                mockk(),
                projects,
                BillingProperties(),
                mockk(),
            )

            handler.enforcesProject("P") shouldBe false
            confirmVerified(projects)
        }
    })
