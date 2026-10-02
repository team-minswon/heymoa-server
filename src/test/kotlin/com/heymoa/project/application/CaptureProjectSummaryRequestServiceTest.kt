package com.heymoa.project.application

import com.heymoa.analysis.infra.ai.AnalysisProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.CannotAcquireLockException
import org.springframework.dao.DataIntegrityViolationException
import java.net.URI
import java.sql.SQLException
import java.time.Duration

class CaptureProjectSummaryRequestServiceTest :
    DescribeSpec({
        val properties = AnalysisProperties(
            ai = AnalysisProperties.AiProperties(URI("http://localhost:8000"), URI("http://localhost:8080")),
            captureRetryBackoff = Duration.ZERO,
        )

        fun submit(capture: CaptureProjectSummaryRequestHandler, using: AnalysisProperties = properties) =
            CaptureProjectSummaryRequestService(capture, using)("user", "workspace", "project", "request", 0, 0)

        describe("요약 최초 저장 재시도") {
            for (key in listOf("pk_project_analysis_requests", "pk_project_concept_summaries")) {
                it("$key 중복은 새 트랜잭션으로 한 번 재접수합니다") {
                    val capture = mockk<CaptureProjectSummaryRequestHandler>()
                    val cause = ConstraintViolationException("duplicate", SQLException(), key)
                    val failure = DataIntegrityViolationException("duplicate", cause)
                    every { capture(any(), any(), any(), any(), any(), any()) } throws failure andThen "saved-body"
                    val service = CaptureProjectSummaryRequestService(capture, properties)
                    service("user", "workspace", "project", "request", 0, 0) shouldBe "saved-body"
                    verify(exactly = 2) { capture(any(), any(), any(), any(), any(), any()) }
                }
            }
            it("외래키 위반은 최초 저장 경합으로 오인해 재시도하지 않습니다") {
                val capture = mockk<CaptureProjectSummaryRequestHandler>()
                val cause = ConstraintViolationException(
                    "foreign key",
                    SQLException(),
                    "fk_project_analysis_requests_project",
                )
                val failure = DataIntegrityViolationException("foreign key", cause)
                every { capture(any(), any(), any(), any(), any(), any()) } throws failure
                shouldThrow<DataIntegrityViolationException> {
                    submit(capture)
                } shouldBe failure
                verify(exactly = 1) { capture(any(), any(), any(), any(), any(), any()) }
            }
        }

        describe("요약 접수의 동시성 실패 재시도") {
            val lockFailure = CannotAcquireLockException("could not serialize access due to concurrent update")

            it("실패가 두 번 이어져도 상한 안이면 풀려 보관한 본문을 돌려줍니다") {
                val capture = mockk<CaptureProjectSummaryRequestHandler>()
                every { capture(any(), any(), any(), any(), any(), any()) } throws lockFailure andThenThrows
                    lockFailure andThen "saved-body"
                submit(capture) shouldBe
                    "saved-body"
                verify(exactly = 3) { capture(any(), any(), any(), any(), any(), any()) }
            }

            it("상한까지 풀리지 않으면 마지막 예외를 그대로 올립니다") {
                val capture = mockk<CaptureProjectSummaryRequestHandler>()
                every { capture(any(), any(), any(), any(), any(), any()) } throws lockFailure
                shouldThrow<CannotAcquireLockException> {
                    submit(capture)
                } shouldBe lockFailure
                verify(exactly = 3) { capture(any(), any(), any(), any(), any(), any()) }
            }

            it("시도 사이에 쉬다가 인터럽트되면 더 시도하지 않고 인터럽트 표시를 되살립니다") {
                val capture = mockk<CaptureProjectSummaryRequestHandler>()
                every { capture(any(), any(), any(), any(), any(), any()) } throws lockFailure
                val interruptible = properties.copy(captureRetryBackoff = Duration.ofMillis(50))
                Thread.currentThread().interrupt()
                try {
                    shouldThrow<CannotAcquireLockException> {
                        submit(capture, interruptible)
                    } shouldBe lockFailure
                    Thread.currentThread().isInterrupted shouldBe true
                } finally {
                    Thread.interrupted()
                }
                verify(exactly = 1) { capture(any(), any(), any(), any(), any(), any()) }
            }

            it("최초 저장 경합과 동시성 실패가 섞여도 전체 시도는 상한을 넘지 않습니다") {
                val capture = mockk<CaptureProjectSummaryRequestHandler>()
                val cause = ConstraintViolationException("duplicate", SQLException(), "pk_project_analysis_requests")
                val duplicate = DataIntegrityViolationException("duplicate", cause)
                every { capture(any(), any(), any(), any(), any(), any()) } throws duplicate andThenThrows
                    lockFailure andThenThrows lockFailure
                shouldThrow<CannotAcquireLockException> { submit(capture) } shouldBe lockFailure
                verify(exactly = 3) { capture(any(), any(), any(), any(), any(), any()) }
            }

            it("동시성 실패가 아닌 예외는 다시 시도하지 않습니다") {
                val capture = mockk<CaptureProjectSummaryRequestHandler>()
                val failure = IllegalStateException("경합이 아닌 다른 문제")
                every { capture(any(), any(), any(), any(), any(), any()) } throws failure
                shouldThrow<IllegalStateException> {
                    submit(capture)
                } shouldBe failure
                verify(exactly = 1) { capture(any(), any(), any(), any(), any(), any()) }
            }
        }
    })
