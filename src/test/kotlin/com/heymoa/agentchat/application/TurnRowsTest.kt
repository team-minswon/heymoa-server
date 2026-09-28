package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.application.dto.TurnRow
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.Instant

/**
 * payload 는 heymoa-ai 가 보낸 것이라 서버가 값을 통제하지 못한다. 계약을 벗어난 프레임에서 어떤 행이
 * 생기고 안 생기는지를 못박는다. 승인 row 를 실제로 읽고 쓰는 길은 [ToolApprovalsIT] 가 덮는다.
 */
class TurnRowsTest :
    DescribeSpec({
        val chatId = "0K9GVJT2C4AP1"
        val approvalId = "0K9GVJT2C4AP2"
        val userId = "0K9GVJT2C4AP3"
        val turnId = "0K9GVJT2C4TRN"
        val parser = AgentChatEventParser(jacksonObjectMapper())

        lateinit var repository: ToolApprovalRepository
        lateinit var turnRows: TurnRows

        beforeTest {
            repository = mockk(relaxed = true)
            turnRows = TurnRows(repository)
        }

        fun event(name: String, json: String) = parser.parse(StreamFrame("1-0", name, json))

        fun rowOf(name: String, json: String, context: ToolContext = ToolContext.EMPTY): TurnRow.Tool? =
            turnRows.of(chatId, listOf(event(name, json)), context) { "테스트" }.singleOrNull() as TurnRow.Tool?

        fun approval(status: ToolApprovalStatus, ownerChatId: String = chatId) =
            ToolApproval.create(approvalId, ownerChatId, turnId, userId, "linear.createIssue", "이슈 생성", null).apply {
                if (status != ToolApprovalStatus.PENDING) resolve(status, Instant.parse("2026-09-16T00:00:00Z"))
            }

        describe("payload 가 JSON object 가 아니면") {
            listOf("[]", """[{"status":"success"}]""", "5").forEach { json ->
                it("행을 안 만든다: $json") {
                    rowOf("tool_call_result", json) shouldBe null
                }
            }
        }

        describe("승인 카드는") {
            it("행을 안 만든다 — 카드는 승인 row 지 메시지 행이 아니다") {
                rowOf("tool_approval_request", """{"approvalId":"$approvalId","tool":"linear.createIssue"}""") shouldBe
                    null
            }
        }

        describe("resolved 의 decision 이 APPROVED·REJECTED 가 아니면") {
            listOf("PENDING", "RESOLVING", "EXPIRED", "YES").forEach { decision ->
                it("행을 안 만들고 승인 row 도 안 본다: $decision") {
                    rowOf("tool_approval_resolved", """{"approvalId":"$approvalId","decision":"$decision"}""") shouldBe
                        null
                    verify(exactly = 0) { repository.findById(any()) }
                }
            }
        }

        describe("resolved 의 승인이 다른 챗 것이면") {
            it("이 챗의 row 로 취급하지 않고 행만 만든다") {
                // chatId 검사가 없으면 챗 A 의 스트림이 챗 B 의 승인을 확정한다.
                every { repository.findById(approvalId) } returns approval(ToolApprovalStatus.PENDING, "0K9GVJT2C4AP9")

                val row = rowOf("tool_approval_resolved", """{"approvalId":"$approvalId","decision":"APPROVED"}""")

                row?.content shouldBe "테스트님이 승인"
                row?.tool shouldBe "unknown"
                row?.decision shouldBe "APPROVED"
                row?.resolves shouldBe null
            }
        }

        describe("같은 승인의 resolved 가 두 번 오면") {
            it("행 하나가 승인을 확정한다") {
                every { repository.findById(approvalId) } returns approval(ToolApprovalStatus.PENDING)
                val resolved = """{"approvalId":"$approvalId","decision":"APPROVED"}"""

                val rows = turnRows.of(
                    chatId,
                    listOf(event("tool_approval_resolved", resolved), event("tool_approval_resolved", resolved)),
                    ToolContext.EMPTY,
                ) { "테스트" }

                (rows.single() as TurnRow.Tool).resolves shouldBe
                    TurnRow.Resolution(approvalId, ToolApprovalStatus.APPROVED)
            }

            it("앞 프레임의 decision 이 계약 밖이어도 뒤의 성한 프레임이 확정한다") {
                every { repository.findById(approvalId) } returns approval(ToolApprovalStatus.PENDING)

                val rows = turnRows.of(
                    chatId,
                    listOf(
                        event("tool_approval_resolved", """{"approvalId":"$approvalId","decision":"YES"}"""),
                        event("tool_approval_resolved", """{"approvalId":"$approvalId","decision":"REJECTED"}"""),
                    ),
                    ToolContext.EMPTY,
                ) { "테스트" }

                (rows.single() as TurnRow.Tool).resolves shouldBe
                    TurnRow.Resolution(approvalId, ToolApprovalStatus.REJECTED)
            }
        }

        describe("이미 REJECTED 인 승인의 resolved 재수신은") {
            it("행을 다시 만들지 않는다") {
                every { repository.findById(approvalId) } returns approval(ToolApprovalStatus.REJECTED)

                rowOf("tool_approval_resolved", """{"approvalId":"$approvalId","decision":"REJECTED"}""") shouldBe null
            }
        }

        describe("result 의 toolCallId 가 문자열이 아니면") {
            it("unknown 으로 fallback 한다") {
                val row = rowOf(
                    "tool_call_result",
                    """{"status":"success","toolCallId":7,"summary":"됐다"}""",
                    ToolContext.EMPTY.copy(tool = mapOf("7" to "linear.createIssue")),
                )

                row?.content shouldBe "됐다"
                row?.tool shouldBe "unknown"
                row?.status shouldBe "success"
            }
        }

        describe("tool_call_result 행은") {
            fun result(json: String, context: ToolContext = ToolContext.EMPTY) =
                rowOf("tool_call_result", json, context)

            fun toolRow(content: String, tool: String, status: String, refs: List<ScopeRef>? = null) =
                TurnRow.Tool(content, tool, null, status, null, refs, Instant.ofEpochMilli(1))

            it("조회 도구는 승인 row 없이 맵의 tool 로 귀속된다") {
                result(
                    """{"toolCallId":"tc-read","status":"success","summary":"이슈 3건 조회됨"}""",
                    ToolContext.EMPTY.copy(tool = mapOf("tc-read" to "linear.list_issues")),
                ) shouldBe toolRow("이슈 3건 조회됨", "linear.list_issues", "success")
            }

            it("summary 가 없으면 시작이 말한 한 줄을 쓴다") {
                result(
                    """{"toolCallId":"tc-read","status":"success"}""",
                    ToolContext.EMPTY.copy(
                        tool = mapOf("tc-read" to "notes.read"),
                        label = mapOf("tc-read" to "회의록 읽기"),
                    ),
                ) shouldBe toolRow("회의록 읽기", "notes.read", "success")
            }

            it("summary 가 있으면 시작 라벨보다 결과가 이긴다") {
                result(
                    """{"toolCallId":"tc-w","status":"success","summary":"APP-1 이슈를 만들었습니다"}""",
                    ToolContext.EMPTY.copy(
                        tool = mapOf("tc-w" to "linear.create_issue"),
                        label = mapOf("tc-w" to "Linear 이슈 만들기"),
                    ),
                ) shouldBe toolRow("APP-1 이슈를 만들었습니다", "linear.create_issue", "success")
            }

            it("summary 도 라벨도 없으면 status 문구로 떨어진다") {
                result("""{"toolCallId":"tc-1","status":"error"}""") shouldBe toolRow("도구 실행 실패", "unknown", "error")
            }

            it("맵에 없는 toolCallId 는 unknown 으로 떨어진다") {
                result(
                    """{"toolCallId":"tc-미등록","status":"success"}""",
                    ToolContext.EMPTY.copy(tool = mapOf("tc-1" to "linear.create_issue")),
                ) shouldBe toolRow("도구 실행 성공", "unknown", "success")
            }

            it("시작이 가리킨 곳이 refs 로 굳는다") {
                val target = ScopeRef(ScopeRefKind.NOTE, "0HZX2K7M9Q4AF", "주간 배포 회의")
                result(
                    """{"toolCallId":"tc-read","status":"success"}""",
                    ToolContext.EMPTY.copy(
                        tool = mapOf("tc-read" to "notes.read"),
                        target = mapOf("tc-read" to target),
                    ),
                )?.refs shouldBe listOf(target)
            }

            it("가리킨 곳이 없으면 refs 도 없다") {
                result(
                    """{"toolCallId":"tc-read","status":"success"}""",
                    ToolContext.EMPTY.copy(tool = mapOf("tc-read" to "linear.list_teams")),
                )?.refs shouldBe null
            }
        }

        describe("contextOf 는") {
            it("재개 구간의 결과를 앞 구간 카드의 도구로 귀속시키고 DB 를 안 본다") {
                val card = event(
                    "tool_approval_request",
                    """{"approvalId":"$approvalId","toolCallId":"tc-1","tool":"linear.create_issue"}""",
                )
                val result = event("tool_call_result", """{"toolCallId":"tc-1","status":"success"}""")

                val context = turnRows.contextOf(chatId, listOf(card, result), listOf(result))

                (turnRows.of(chatId, listOf(result), context) { "테스트" }.single() as TurnRow.Tool).tool shouldBe
                    "linear.create_issue"
                verify(exactly = 0) { repository.findById(any()) }
            }
        }
    })
