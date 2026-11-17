package com.heymoa.agentchat.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe

class AgentChatTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AB"
        val workspaceId = "0HZX2K7M9Q4AA"

        describe("생성은") {
            it("워크스페이스만 든다") {
                val chat = AgentChat.create(userId, workspaceId, "질문")
                chat.workspaceId shouldBe workspaceId
            }

            it("활성 표시를 안 든다") {
                AgentChat::class.java.declaredFields.map { it.name } shouldNotContain "active"
            }

            it("회의록을 소유하지 않는다") {
                AgentChat::class.java.declaredFields.map { it.name } shouldNotContain "noteId"
            }
        }

        describe("식별자 검증은") {
        }

        describe("제목은") {
            it("빈 값이면 기본값으로 생성된다") {
                AgentChat.create(userId, workspaceId, "   ").title shouldBe "새 대화"
            }

            it("직접 준 제목은 사용자 제목이고 없으면 기본값이다") {
                AgentChat.create(userId, workspaceId, "원래").titleSource shouldBe AgentChatTitleSource.USER
                AgentChat.create(userId, workspaceId, null).titleSource shouldBe AgentChatTitleSource.DEFAULT
            }

            it("제어문자를 공백으로 접는다") {
                AgentChat.create(userId, workspaceId, "주간\n회의").title shouldBe "주간 회의"
            }

            it("200자를 넘는 제목을 거부한다") {
                shouldThrow<IllegalArgumentException> { AgentChat.create(userId, workspaceId, "가".repeat(201)) }
            }
        }

        describe("첫 질문으로 짓는 제목은") {
            it("범위 칩을 빼고 질문 본문만 남긴다") {
                val chat = AgentChat.create(userId, workspaceId, null)
                chat.titleFromFirstQuestion("@[9월 킥오프](noteId:0HZX2K7M9Q4AC)  에서 @[출시](projectId:0HZX2K7M9Q4AD) 뭐라고 했지")
                chat.title shouldBe "에서 뭐라고 했지"
                chat.titleSource shouldBe AgentChatTitleSource.QUESTION
            }

            it("범위 칩만 있는 질문이면 새 대화로 남는다") {
                val chat = AgentChat.create(userId, workspaceId, null)
                chat.titleFromFirstQuestion("@[9월 킥오프](noteId:0HZX2K7M9Q4AC) ")
                chat.title shouldBe "새 대화"
                chat.titleSource shouldBe AgentChatTitleSource.DEFAULT
            }

            it("마커가 200자 경계에 걸려도 반쯤 잘린 표기가 안 남는다") {
                val chat = AgentChat.create(userId, workspaceId, null)
                chat.titleFromFirstQuestion("가".repeat(190) + "@[회의](noteId:0HZX2K7M9Q4AC) 뒤")
                chat.title shouldBe "가".repeat(190) + " 뒤"
            }

            it("한 줄로 접히고 상한을 넘으면 거절하지 않고 자른다") {
                val chat = AgentChat.create(userId, workspaceId, null)
                chat.titleFromFirstQuestion("첫 줄\n둘째 줄 " + "가".repeat(300))
                chat.title shouldBe ("첫 줄 둘째 줄 " + "가".repeat(300)).take(AgentChat.MAX_TITLE_LENGTH)
            }

            it("두 번째 질문은 제목을 안 바꾼다") {
                val chat = AgentChat.create(userId, workspaceId, null)
                chat.titleFromFirstQuestion("첫 질문")
                chat.titleFromFirstQuestion("두 번째 질문")
                chat.title shouldBe "첫 질문"
            }

            it("직접 지은 제목을 덮지 않는다") {
                val chat = AgentChat.create(userId, workspaceId, "내가 정한 제목")
                chat.titleFromFirstQuestion("첫 질문")
                chat.title shouldBe "내가 정한 제목"
            }
        }
    })
