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

/** Postgres 직렬화 실패(40001)를 Spring 6 은 `PessimisticLockingFailureException` 으로 옮깁니다(`CannotSerializeTransactionException` 은 deprecated). */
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
