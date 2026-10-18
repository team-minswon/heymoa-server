package com.heymoa.project.application

import com.heymoa.project.domain.Project
import com.heymoa.shared.application.event.WorkspaceCreatedEvent
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot

class CreateDefaultProjectOnWorkspaceCreatedTest :
    DescribeSpec({
        describe("워크스페이스가 만들어지면") {
            it("그 워크스페이스에 「일반」 프로젝트를 만든다") {
                val saved = slot<Project>()
                val repository = mockk<ProjectRepository>()
                every { repository.save(capture(saved)) } answers { firstArg() }

                CreateDefaultProjectOnWorkspaceCreated(repository).on(WorkspaceCreatedEvent("01WORKSPACE01"))

                saved.captured.workspaceId shouldBe "01WORKSPACE01"
                saved.captured.name shouldBe "일반"
            }
        }
    })
