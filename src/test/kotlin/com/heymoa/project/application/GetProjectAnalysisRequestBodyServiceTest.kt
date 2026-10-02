package com.heymoa.project.application

import com.heymoa.project.application.exception.ProjectAnalysisRequestNotFoundException
import com.heymoa.project.application.exception.ProjectAnalysisRequestSupersededException
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRequest
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

private const val PROJECT_ID = "0HZX2K7M9Q4AE"
private const val REQUEST_ID = "0HZX2K7M9Q4AR"
private const val NEWER_ID = "0HZX2K7M9Q4AS"
private const val BODY = """{"requestId":"0HZX2K7M9Q4AR","inputs":{"project":{}}}"""

/** 최신 행을 고르는 쿼리는 [com.heymoa.project.presentation.api.InternalProjectAnalysisControllerApiTest] 가 본다. */
class GetProjectAnalysisRequestBodyServiceTest :
    DescribeSpec({
        fun request(id: String) = ProjectAnalysisRequest.create(
            id,
            PROJECT_ID,
            "0HZX2K7M9Q4AU",
            ProjectAnalysisPurpose.CONCEPT_SUMMARY,
            0,
            0,
            if (id == REQUEST_ID) BODY else "{}",
        )

        fun service(latestId: String?): GetProjectAnalysisRequestBodyService {
            val requests = mockk<ProjectAnalysisRequestRepository> {
                every { findById(REQUEST_ID) } returns request(REQUEST_ID)
                every { findById("없는-요청") } returns null
                every {
                    findLatestByProjectIdAndPurpose(PROJECT_ID, ProjectAnalysisPurpose.CONCEPT_SUMMARY)
                } returns latestId?.let { request(it) }
            }
            return GetProjectAnalysisRequestBodyService(requests)
        }

        it("최신이면 보관한 본문을 그대로 준다") {
            service(REQUEST_ID)(REQUEST_ID) shouldBe BODY
        }

        it("같은 프로젝트·목적에 더 새 요청이 있으면 요청 없음과 다른 밀림 예외다") {
            shouldThrow<ProjectAnalysisRequestSupersededException> { service(NEWER_ID)(REQUEST_ID) }
        }

        it("요청 행이 없으면 404 다") {
            shouldThrow<ProjectAnalysisRequestNotFoundException> { service(REQUEST_ID)("없는-요청") }
        }
    })
