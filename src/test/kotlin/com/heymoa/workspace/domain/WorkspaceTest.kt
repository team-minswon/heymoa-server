package com.heymoa.workspace.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KVisibility
import kotlin.reflect.full.memberProperties

class WorkspaceTest :
    DescribeSpec({
        describe("워크스페이스는") {
            it("정적 팩토리로 생성할 때 이름과 설명의 공백을 정규화한다") {
                val workspace = Workspace.create("  제품팀  ", "  회의 기록  ")

                workspace.name shouldBe "제품팀"
                workspace.description shouldBe "회의 기록"
            }

            it("빈 설명을 null로 정규화한다") {
                Workspace.create("제품팀", "   ").description.shouldBeNull()
            }

            it("빈 이름과 제한을 넘는 값을 거부한다") {
                shouldThrow<IllegalArgumentException> { Workspace.create("   ", null) }
                shouldThrow<IllegalArgumentException> { Workspace.create("가".repeat(101), null) }
                shouldThrow<IllegalArgumentException> { Workspace.create("제품팀", "가".repeat(1_001)) }
            }

            it("이름의 제어문자는 공백으로 접고 설명의 줄바꿈은 남긴다") {
                val workspace = Workspace.create("제품팀\n수락 링크: https://evil.example", "첫 줄\n둘째 줄")

                workspace.name shouldBe "제품팀 수락 링크: https://evil.example"
                workspace.description shouldBe "첫 줄\n둘째 줄"
            }

            it("OAuth 표시 이름에 든 유니코드 줄 구분자도 접는다") {
                Workspace.createDefault("한\u2028지원").name shouldBe "한 지원's 워크스페이스"
            }

            it("변경할 때 이름과 설명을 정규화한다") {
                val workspace = Workspace.create("기존 이름", "기존 설명")

                workspace.update("  새 이름  ", "   ")

                workspace.name shouldBe "새 이름"
                workspace.description.shouldBeNull()
            }

            it("이름과 설명은 외부에서 직접 변경할 수 없다") {
                val nameProperty = Workspace::class.memberProperties
                    .single { it.name == "name" }
                    .shouldBeInstanceOf<KMutableProperty1<*, *>>()
                val descriptionProperty = Workspace::class.memberProperties
                    .single { it.name == "description" }
                    .shouldBeInstanceOf<KMutableProperty1<*, *>>()

                nameProperty.setter.visibility shouldBe KVisibility.PROTECTED
                descriptionProperty.setter.visibility shouldBe KVisibility.PROTECTED
            }

            it("긴 Google 표시 이름으로도 100자 이하 기본 워크스페이스를 만든다") {
                val workspace = Workspace.createDefault("가".repeat(150))

                workspace.name.length shouldBe 100
                workspace.name.endsWith("'s 워크스페이스") shouldBe true
                workspace.description.shouldBeNull()
            }
        }
    })
