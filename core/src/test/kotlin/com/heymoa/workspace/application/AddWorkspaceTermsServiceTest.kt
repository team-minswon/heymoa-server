package com.heymoa.workspace.application

import com.heymoa.shared.domain.RejectedTerm
import com.heymoa.shared.domain.TermRejectReason
import com.heymoa.workspace.application.dto.AddWorkspaceTermsCommand
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceTerm
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

class AddWorkspaceTermsServiceTest :
    DescribeSpec({
        val accessHandler = mockk<WorkspaceAccessHandler>()
        val workspaces = mockk<WorkspaceRepository>()
        val terms = mockk<WorkspaceTermRepository>()
        val service = AddWorkspaceTermsService(accessHandler, workspaces, terms)

        fun stored(id: String, term: String) = WorkspaceTerm.restore(id, "W", term, Instant.EPOCH)

        beforeTest {
            clearMocks(accessHandler, workspaces, terms)
            every { accessHandler.requireMember("W", "U") } returns mockk()
            every { workspaces.findByIdForUpdate("W") } returns mockk<Workspace>()
            every { terms.findAllByWorkspaceId("W") } returns emptyList()
            every { terms.save(any()) } answers
                { stored("N${firstArg<WorkspaceTerm>().term}", firstArg<WorkspaceTerm>().term) }
        }

        describe("용어를 한 번에 더하면") {
            it("새 용어·이미 있는 용어·거절을 항목마다 가른다") {
                every { terms.findAllByWorkspaceId("W") } returns listOf(stored("T0", "kafka"))

                val result =
                    service(
                        AddWorkspaceTermsCommand("U", "W", listOf("HeyMoa", "Kafka", "heymoa", " ", "가".repeat(41))),
                    )

                result.added.map { it.term } shouldBe listOf("HeyMoa")
                result.existing.map { it.termId } shouldBe listOf("T0")
                result.rejected.map { it.reason } shouldBe listOf(TermRejectReason.BLANK, TermRejectReason.TOO_LONG)
            }

            it("한도까지만 넣고 나머지는 LIMIT 으로 돌려준다 — 요청을 통째로 막지 않는다") {
                every { terms.findAllByWorkspaceId("W") } returns (1..199).map { stored("T$it", "용어$it") }

                val result = service(AddWorkspaceTermsCommand("U", "W", listOf("A", "B", "C")))

                result.added.map { it.term } shouldBe listOf("A")
                result.rejected shouldBe
                    listOf(RejectedTerm("B", TermRejectReason.LIMIT), RejectedTerm("C", TermRejectReason.LIMIT))
                verify(exactly = 1) { terms.save(any()) }
            }

            it("행을 잠그지 못하면 찾을 수 없음이다") {
                every { workspaces.findByIdForUpdate("W") } returns null

                shouldThrow<WorkspaceNotFoundException> { service(AddWorkspaceTermsCommand("U", "W", listOf("A"))) }
            }
        }
    })
