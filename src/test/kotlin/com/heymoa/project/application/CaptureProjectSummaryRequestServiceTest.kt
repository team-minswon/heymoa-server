package com.heymoa.project.application

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import java.sql.SQLException

class CaptureProjectSummaryRequestServiceTest :
    DescribeSpec({
        describe("요약 최초 저장 재시도") {
            for (key in listOf("project_analysis_requests_pkey", "project_concept_summaries_pkey")) {
                it("$key 중복은 새 트랜잭션으로 한 번 재접수합니다") {
                    val capture = mockk<CaptureProjectSummaryRequestHandler>()
                    val cause = ConstraintViolationException("duplicate", SQLException(), key)
                    val failure = DataIntegrityViolationException("duplicate", cause)
                    every { capture(any(), any(), any(), any(), any(), any()) } throws failure andThen "saved-body"
                    val service = CaptureProjectSummaryRequestService(capture)
                    service("user", "workspace", "project", "request", 0, 0) shouldBe "saved-body"
                    verify(exactly = 2) { capture(any(), any(), any(), any(), any(), any()) }
                }
            }
            it("외래키 위반은 최초 저장 경합으로 오인해 재시도하지 않습니다") {
                val capture = mockk<CaptureProjectSummaryRequestHandler>()
                val cause = ConstraintViolationException(
                    "foreign key",
                    SQLException(),
                    "project_analysis_requests_project_id_fkey",
                )
                val failure = DataIntegrityViolationException("foreign key", cause)
                every { capture(any(), any(), any(), any(), any(), any()) } throws failure
                shouldThrow<DataIntegrityViolationException> {
                    CaptureProjectSummaryRequestService(capture)("user", "workspace", "project", "request", 0, 0)
                } shouldBe failure
                verify(exactly = 1) { capture(any(), any(), any(), any(), any(), any()) }
            }
        }
    })
