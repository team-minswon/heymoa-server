package com.heymoa.workspace.application

import com.heymoa.shared.application.exception.TermLimitExceededException
import com.heymoa.workspace.application.dto.AddWorkspaceTermCommand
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

class AddWorkspaceTermServiceTest :
    DescribeSpec({
        val accessHandler = mockk<WorkspaceAccessHandler>()
        val workspaces = mockk<WorkspaceRepository>()
        val terms = mockk<WorkspaceTermRepository>()
        val service = AddWorkspaceTermService(accessHandler, workspaces, terms)
        val command = AddWorkspaceTermCommand("U", "W", "  HeyMoa ")

        fun stored(id: String, term: String) = WorkspaceTerm.restore(id, "W", term, Instant.EPOCH)

        beforeTest {
            clearMocks(accessHandler, workspaces, terms)
            every { accessHandler.requireMember("W", "U") } returns mockk()
            every { workspaces.findByIdForUpdate("W") } returns mockk<Workspace>()
        }

        describe("용어를 더하면") {
            it("새 용어를 정규화해 저장하고 만들었다고 알린다") {
                every { terms.findByWorkspaceIdAndKey("W", "heymoa") } returns null
                every { terms.countByWorkspaceId("W") } returns 199
                every { terms.save(any()) } answers { stored("T1", firstArg<WorkspaceTerm>().term) }

                val added = service(command)

                added.created shouldBe true
                added.term.term shouldBe "HeyMoa"
                verify { terms.save(match { it.term == "HeyMoa" && it.workspaceId == "W" }) }
            }

            it("같은 용어가 있으면 새로 만들지 않고 그 항목을 돌려준다 — 한도여도 마찬가지다") {
                every { terms.findByWorkspaceIdAndKey("W", "heymoa") } returns stored("T0", "heymoa")
                every { terms.countByWorkspaceId("W") } returns 200

                val added = service(command)

                added.created shouldBe false
                added.term.termId shouldBe "T0"
                verify(exactly = 0) { terms.save(any()) }
            }

            it("200개를 채웠으면 거절한다") {
                every { terms.findByWorkspaceIdAndKey("W", "heymoa") } returns null
                every { terms.countByWorkspaceId("W") } returns 200

                shouldThrow<TermLimitExceededException> { service(command) }
                verify(exactly = 0) { terms.save(any()) }
            }

            it("행을 잠그지 못하면(워크스페이스가 없으면) 찾을 수 없음이다") {
                every { workspaces.findByIdForUpdate("W") } returns null

                shouldThrow<WorkspaceNotFoundException> { service(command) }
            }
        }
    })
