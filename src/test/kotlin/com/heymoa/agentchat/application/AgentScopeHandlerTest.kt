package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentScopeDeniedException
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

private const val TURN = "turn-1"
private const val PROJECT_A = "project-a"
private const val PROJECT_B = "project-b"
private const val NOTE_A1 = "note-a1"
private const val NOTE_A2 = "note-a2"
private const val NOTE_B1 = "note-b1"

class AgentScopeHandlerTest :
    DescribeSpec({
        val messages = mockk<AgentChatMessageRepository>()
        val dao = mockk<ScopeQueryDao>()
        val handler = AgentScopeHandler(messages, dao)
        val projectOf = mapOf(NOTE_A1 to PROJECT_A, NOTE_A2 to PROJECT_A, NOTE_B1 to PROJECT_B)

        beforeEach {
            clearMocks(messages, dao)
            every { dao.findProjectIdsOfNotes(any()) } answers {
                firstArg<Collection<String>>().mapNotNull(projectOf::get).toSet()
            }
        }

        fun cards(vararg refs: ScopeRef) {
            every { messages.findUserMessageByTurnId(TURN) } returns
                AgentChatMessage.createUser("chat-1", TURN, "질문", refs.toList())
        }

        fun allows(target: AgentScopeTarget, id: String, write: Boolean = true): Boolean = try {
            handler.require(TURN, target, id, write)
            true
        } catch (_: AgentScopeDeniedException) {
            false
        }

        val note = { id: String -> ScopeRef(ScopeRefKind.NOTE, id) }
        val project = { id: String -> ScopeRef(ScopeRefKind.PROJECT, id) }

        describe("카드가 없는 턴") {
            it("어느 대상이든 허용하고 노트를 조회하지 않는다") {
                cards()

                AgentScopeTarget.entries.forEach {
                    shouldNotThrowAny { handler.require(TURN, it, NOTE_B1, write = true) }
                }
                handler.visibleProjects(TURN) shouldBe null
                verify(exactly = 0) { dao.findProjectIdsOfNotes(any()) }
            }
        }

        describe("프로젝트 카드") {
            it("그 프로젝트와 그 노트·할 일을 허용하고 다른 프로젝트는 거절한다") {
                cards(project(PROJECT_A))

                allows(AgentScopeTarget.PROJECT, PROJECT_A) shouldBe true
                allows(AgentScopeTarget.NOTE, NOTE_A2) shouldBe true
                allows(AgentScopeTarget.TASK, PROJECT_A) shouldBe true
                allows(AgentScopeTarget.PROJECT, PROJECT_B) shouldBe false
                allows(AgentScopeTarget.NOTE, NOTE_B1) shouldBe false
                allows(AgentScopeTarget.TASK, PROJECT_B) shouldBe false
            }
        }

        describe("노트 카드") {
            it("그 노트와 그 노트가 속한 프로젝트의 할 일을 허용한다") {
                cards(note(NOTE_A1))

                allows(AgentScopeTarget.NOTE, NOTE_A1) shouldBe true
                allows(AgentScopeTarget.TASK, PROJECT_A) shouldBe true
            }

            it("같은 프로젝트의 다른 노트와 그 프로젝트의 할 일 밖 쓰기는 허용하지 않는다") {
                cards(note(NOTE_A1))

                allows(AgentScopeTarget.NOTE, NOTE_A2) shouldBe false
                allows(AgentScopeTarget.PROJECT, PROJECT_A) shouldBe false
                allows(AgentScopeTarget.TASK, PROJECT_B) shouldBe false
            }

            it("그 노트가 속한 프로젝트는 읽기로 보이고 다른 프로젝트는 안 보인다") {
                cards(note(NOTE_A1))

                allows(AgentScopeTarget.PROJECT, PROJECT_A, write = false) shouldBe true
                allows(AgentScopeTarget.PROJECT, PROJECT_B, write = false) shouldBe false
                handler.visibleProjects(TURN) shouldBe setOf(PROJECT_A)
            }
        }

        describe("여러 카드") {
            it("각 카드가 허용하는 대상의 합집합이다") {
                cards(note(NOTE_A1), project(PROJECT_B))

                allows(AgentScopeTarget.NOTE, NOTE_A1) shouldBe true
                allows(AgentScopeTarget.NOTE, NOTE_B1) shouldBe true
                allows(AgentScopeTarget.NOTE, NOTE_A2) shouldBe false
                handler.visibleProjects(TURN) shouldBe setOf(PROJECT_A, PROJECT_B)
            }
        }

        describe("한 번 푼 카드") {
            it("할 일 판정마다 다시 조회하지 않는다") {
                cards(note(NOTE_A1))
                val resolved = handler.cardsOf(TURN)

                repeat(3) { handler.require(TURN, resolved, AgentScopeTarget.TASK, PROJECT_A, write = true) }
                shouldThrow<AgentScopeDeniedException> {
                    handler.require(TURN, resolved, AgentScopeTarget.TASK, PROJECT_B, write = true)
                }

                verify(exactly = 1) { messages.findUserMessageByTurnId(TURN) }
                verify(exactly = 1) { dao.findProjectIdsOfNotes(any()) }
            }
        }

        describe("워크스페이스·무관 대상") {
            it("카드가 있어도 막지 않는다") {
                cards(note(NOTE_A1))

                allows(AgentScopeTarget.WORKSPACE, "workspace-1") shouldBe true
                allows(AgentScopeTarget.NONE, "notification-1") shouldBe true
            }
        }

        it("범위 밖 거절은 대상 id 를 메시지에 싣지 않는다") {
            cards(note(NOTE_A1))

            val e =
                shouldThrow<AgentScopeDeniedException> {
                    handler.require(TURN, AgentScopeTarget.NOTE, NOTE_B1, write = true)
                }
            (e.message?.contains(NOTE_B1) ?: false) shouldBe false
        }
    })
