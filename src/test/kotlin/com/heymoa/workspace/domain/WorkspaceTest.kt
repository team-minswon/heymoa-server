package com.heymoa.workspace.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

class WorkspaceTest :
    DescribeSpec({
        describe("워크스페이스는") {
            it("이름과 설명의 공백을 정규화한다") {
                val workspace = Workspace("  제품팀  ", "  회의 기록  ")

                workspace.name shouldBe "제품팀"
                workspace.description shouldBe "회의 기록"
            }

            it("빈 설명을 null로 정규화한다") {
                Workspace("제품팀", "   ").description.shouldBeNull()
            }

            it("빈 이름과 제한을 넘는 값을 거부한다") {
                shouldThrow<IllegalArgumentException> { Workspace("   ", null) }
                shouldThrow<IllegalArgumentException> { Workspace("가".repeat(101), null) }
                shouldThrow<IllegalArgumentException> { Workspace("제품팀", "가".repeat(1_001)) }
            }

            it("긴 Google 표시 이름으로도 100자 이하 기본 이름을 만든다") {
                Workspace.defaultName("가".repeat(150)).length shouldBe 100
            }
        }
    })
