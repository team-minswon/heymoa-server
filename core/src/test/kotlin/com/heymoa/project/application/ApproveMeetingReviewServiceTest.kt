package com.heymoa.project.application

import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.dao.PessimisticLockingFailureException

/**
 * 던지는 것은 `PessimisticLockingFailureException` 입니다. Postgres 의 직렬화 실패(40001)를
 * 스프링이 옮기는 자리가 거기이고 -- `CannotSerializeTransactionException` 은 6.0.3 에서
 * 이것으로 대체되며 deprecated 됐습니다 -- 서비스가 잡는 것은 더 위의
 * `ConcurrencyFailureException` 이라 좁혀 잡을 이유도 없습니다.
 */
class ApproveMeetingReviewServiceTest :
    DescribeSpec({
        describe("승인 경합") {
            val command = mockk<ApproveMeetingReviewCommand>(relaxed = true)
            val result = mockk<MeetingApprovalResult>()

            it("직렬화 실패는 새 트랜잭션으로 한 번 다시 시도합니다") {
                val approve = mockk<ApproveMeetingReviewHandler>()
                every { approve(command) } throws PessimisticLockingFailureException("race") andThen result
                ApproveMeetingReviewService(approve)(command) shouldBe result
                verify(exactly = 2) { approve(command) }
            }

            it("두 번째도 실패하면 500 이 아니라 승인 충돌로 답합니다") {
                val approve = mockk<ApproveMeetingReviewHandler>()
                every { approve(command) } throws PessimisticLockingFailureException("race")
                shouldThrow<ProjectKnowledgeConflictException> { ApproveMeetingReviewService(approve)(command) }
                    .message shouldBe "CONCURRENT_APPROVAL"
                verify(exactly = 2) { approve(command) }
            }
        }
    })
