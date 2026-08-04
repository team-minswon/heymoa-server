package com.heymoa.project.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

class ProjectTest :
    DescribeSpec({
        describe("Project를 생성하면") {
            it("이름과 설명의 공백을 제거한다") {
                val project = Project.create("0HZX2K7M9Q4AB", " 제품 출시 ", " 회의 맥락 ")

                project.name shouldBe "제품 출시"
                project.description shouldBe "회의 맥락"
            }

            it("빈 설명을 null로 정규화한다") {
                Project.create("0HZX2K7M9Q4AB", "제품 출시", "   ").description.shouldBeNull()
            }

            it("빈 이름을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    Project.create("0HZX2K7M9Q4AB", "   ")
                }
            }

            it("백 자를 넘는 이름과 천 자를 넘는 설명을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    Project.create("0HZX2K7M9Q4AB", "가".repeat(101))
                }
                shouldThrow<IllegalArgumentException> {
                    Project.create("0HZX2K7M9Q4AB", "제품 출시", "가".repeat(1_001))
                }
            }

            it("이름의 제어문자는 공백으로 접고 설명의 줄바꿈은 남긴다") {
                val project = Project.create("0HZX2K7M9Q4AB", "제품\n출시", "첫 줄\n둘째 줄")

                project.name shouldBe "제품 출시"
                project.description shouldBe "첫 줄\n둘째 줄"
            }

            it("열세 자리가 아닌 워크스페이스 ID를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    Project.create("short", "제품 출시")
                }
            }
        }

        describe("Project를 수정하면") {
            it("생성과 같은 정규화 규칙을 적용한다") {
                val project = Project.create("0HZX2K7M9Q4AB", "기존")

                project.update(" 변경 ", "   ")

                project.name shouldBe "변경"
                project.description.shouldBeNull()
            }
        }
    })
