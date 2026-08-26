package com.heymoa.contextclassification.application

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataAccessResourceFailureException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class RelayContextOutboxServiceTest :
    DescribeSpec({
        val occurredAt = Instant.parse("2026-08-25T00:00:00Z")
        val row = ContextOutboxRow(
            ContextOutboxSource.OPERATION,
            "0HZX2K7M9Q4AB",
            "0HZX2K7M9Q4AD",
            "0HZX2K7M9Q4AE",
            "0J00000000RN1",
            0,
            "CONTEXT_CANDIDATE_OPERATION_COMMITTED",
            2,
            "{}",
            occurredAt,
        )

        describe("transient infrastructure failure") {
            it("pending query 예외를 terminal 처리하지 않고 전파한다") {
                val repository = mockk<ContextOutboxDeliveryRepository>()
                every { repository.lockPending(10) } throws DataAccessResourceFailureException("db unavailable")
                val service = service(repository, occurredAt)

                shouldThrow<DataAccessResourceFailureException> { service(10) }

                verify(exactly = 0) { repository.markPublished(any(), any()) }
                verify(exactly = 0) { repository.markFailed(any(), any(), any()) }
            }

            it("poison markFailed 예외를 삼키지 않고 pending으로 남긴다") {
                val repository = mockk<ContextOutboxDeliveryRepository>()
                every { repository.lockPending(10) } returns listOf(row)
                every {
                    repository.markFailed(row, occurredAt, ContextOutboxFailureCode.PAYLOAD_DECODE_FAILED)
                } throws DataAccessResourceFailureException("mark failed")
                val service = service(repository, occurredAt)

                shouldThrow<DataAccessResourceFailureException> { service(10) }

                verify(exactly = 0) { repository.markPublished(any(), any()) }
                verify(exactly = 1) {
                    repository.markFailed(row, occurredAt, ContextOutboxFailureCode.PAYLOAD_DECODE_FAILED)
                }
            }
        }
    }) {
    companion object {
        private fun service(repository: ContextOutboxDeliveryRepository, instant: Instant) = RelayContextOutboxService(
            repository,
            ContextOutboxMessageCodec(jacksonObjectMapper().findAndRegisterModules()),
            mockk<ContextCandidateViewerQueryDao>(),
            mockk<ApplicationEventPublisher>(),
            Clock.fixed(instant, ZoneOffset.UTC),
        )
    }
}
