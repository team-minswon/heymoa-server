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
import java.time.Clock
import java.time.Instant

/**
 * payload는 heymoa-ai가 보낸 것이라 서버가 값을 통제하지 못한다. 계약을 벗어난 형태에서
 * 무엇이 무시되고 무엇이 통과하는지를 못박는다 — DB가 필요 없는 분기라 단위 테스트다.
 * DB 왕복이 필요한 등록·확정과 승인 row 로 도구 이름을 찾는 길은 [ToolApprovalEventHandlerIT]가 덮는다.
 */
class ToolApprovalEventHandlerTest :
    DescribeSpec({
        val chatId = "0K9GVJT2C4AP1"
        val approvalId = "0K9GVJT2C4AP2"
        val userId = "0K9GVJT2C4AP3"
        val turnId = "0K9GVJT2C4TRN"

        lateinit var repository: ToolApprovalRepository
        lateinit var handler: ToolApprovalEventHandler

        beforeTest {
            repository = mockk(relaxed = true)
            handler =
                ToolApprovalEventHandler(repository, jacksonObjectMapper(), mockk(relaxed = true), Clock.systemUTC())
        }

        fun frame(event: String, json: String) = StreamFrame("1-0", event, json)

        fun register(json: String) = handler.register(
            chatId,
            turnId,
            userId,
            frame(ToolApprovalEventHandler.EVENT_APPROVAL_REQUEST, json),
            ToolContext.EMPTY,
        )

        fun rowOf(event: String, json: String, context: ToolContext = ToolContext.EMPTY) =
            handler.rowOf(chatId, { "테스트" }, frame(event, json), context)

        fun approval(status: ToolApprovalStatus, ownerChatId: String = chatId) =
            ToolApproval.create(approvalId, ownerChatId, turnId, userId, "linear.createIssue", "이슈 생성", null).apply {
                if (status != ToolApprovalStatus.PENDING) resolve(status, Instant.parse("2026-09-16T00:00:00Z"))
            }

        describe("payload가 JSON object가 아니면") {
            // readTree는 배열·스칼라도 성공적으로 파싱하므로 "파싱 실패"만으로는 안 걸러진다.
            //
            // `parse`의 `isObject` 검사를 지워도 이 테스트는 통과한다 — 돌연변이로 확인했다.
            // `text()`의 `isString` 가드가 이미 전부 막기 때문이다(배열·스칼라에 `path()`를
            // 부르면 MissingNode다). 즉 `isObject`는 의도를 드러내는 중복 검사이고, 지웠을 때
            // 달라지는 것은 로그 문구뿐이다. 로그 텍스트를 단언해 억지로 잡지 않는다 —
            // 여기서 못박는 것은 "object가 아닌 payload는 no-op"이라는 관찰 가능한 계약이다.
            listOf("[]", """[{"approvalId":"0K9GVJT2C4AP2"}]""", "5").forEach { json ->
                it("무시한다: $json") {
                    register(json) shouldBe null
                    rowOf(ToolApprovalEventHandler.EVENT_CALL_RESULT, json) shouldBe null
                    verify(exactly = 0) { repository.insertIfAbsent(any()) }
                }
            }
        }

        describe("필드가 문자열이 아니거나 비어 있으면") {
            // 계약은 문자열인데 AI가 숫자·객체·배열·빈 문자열을 보낼 수 있다. asString()은 숫자를
            // "42"로 강제 변환하므로 isString 검사가 없으면 그대로 도구 이름이 된다.
            listOf(
                "숫자" to """{"approvalId":"0K9GVJT2C4AP2","tool":42}""",
                "객체" to """{"approvalId":"0K9GVJT2C4AP2","tool":{"name":"x"}}""",
                "배열" to """{"approvalId":"0K9GVJT2C4AP2","tool":["x"]}""",
                "null" to """{"approvalId":"0K9GVJT2C4AP2","tool":null}""",
                "빈 문자열" to """{"approvalId":"0K9GVJT2C4AP2","tool":""}""",
                "공백만" to """{"approvalId":"0K9GVJT2C4AP2","tool":"   "}""",
            ).forEach { (what, json) ->
                it("누락으로 본다: tool이 $what") {
                    register(json) shouldBe null
                    verify(exactly = 0) { repository.insertIfAbsent(any()) }
                }
            }

            it("approvalId만 없어도 등록하지 않는다") {
                // IT는 tool만 없는 쪽을 덮는다. 둘 중 하나만 빠져도 막혀야 한다.
                register("""{"tool":"linear.createIssue"}""") shouldBe null
                verify(exactly = 0) { repository.insertIfAbsent(any()) }
            }
        }

        describe("승인 카드는") {
            it("행을 안 만든다 — 카드는 승인 row 지 메시지 행이 아니다") {
                rowOf(
                    ToolApprovalEventHandler.EVENT_APPROVAL_REQUEST,
                    """{"approvalId":"$approvalId","tool":"linear.createIssue"}""",
                ) shouldBe null
            }
        }

        describe("resolved의 decision이 APPROVED·REJECTED가 아니면") {
            // valueOf는 통과하지만 확정 결정이 아닌 값들이다. 이것을 걸러내지 않으면
            // ToolApproval.resolve의 check가 터져 중계 스트림이 끊긴다.
            listOf("PENDING", "RESOLVING", "EXPIRED", "YES").forEach { decision ->
                it("행도 확정도 없다: $decision") {
                    val json = """{"approvalId":"$approvalId","decision":"$decision"}"""

                    rowOf(ToolApprovalEventHandler.EVENT_APPROVAL_RESOLVED, json) shouldBe null
                    handler.resolve(chatId, frame(ToolApprovalEventHandler.EVENT_APPROVAL_RESOLVED, json))

                    verify(exactly = 0) { repository.findById(any()) }
                }
            }
        }

        describe("resolved의 승인이 다른 챗 것이면") {
            it("이 챗의 row로 취급하지 않고 행만 만든다") {
                // chatId 검사가 없으면 챗 A의 스트림이 챗 B의 승인을 확정한다.
                val other = approval(ToolApprovalStatus.PENDING, ownerChatId = "0K9GVJT2C4AP9")
                every { repository.findById(approvalId) } returns other
                val json = """{"approvalId":"$approvalId","decision":"APPROVED"}"""

                val row = rowOf(ToolApprovalEventHandler.EVENT_APPROVAL_RESOLVED, json)
                handler.resolve(chatId, frame(ToolApprovalEventHandler.EVENT_APPROVAL_RESOLVED, json))

                other.status shouldBe ToolApprovalStatus.PENDING
                // 남의 summary·tool도 새지 않는다 — row 없음과 같은 취급이다.
                row?.content shouldBe "테스트님이 승인"
                row?.tool shouldBe "unknown"
                row?.decision shouldBe "APPROVED"
            }
        }

        describe("이미 REJECTED인 승인의 resolved 재수신은") {
            it("행을 다시 만들지 않는다") {
                // IT는 APPROVED 재수신만 덮는다. || 의 오른쪽이다.
                every { repository.findById(approvalId) } returns approval(ToolApprovalStatus.REJECTED)

                rowOf(
                    ToolApprovalEventHandler.EVENT_APPROVAL_RESOLVED,
                    """{"approvalId":"$approvalId","decision":"REJECTED"}""",
                ) shouldBe null
            }
        }

        describe("result의 toolCallId가 문자열이 아니면") {
            it("unknown으로 fallback한다") {
                val row = rowOf(
                    ToolApprovalEventHandler.EVENT_CALL_RESULT,
                    """{"status":"success","toolCallId":7,"summary":"됐다"}""",
                    ToolContext.EMPTY.copy(tool = mapOf("7" to "linear.createIssue")),
                )

                // 숫자 7이 "7"로 변환돼 맵에 맞아 버리면 안 된다.
                row?.content shouldBe "됐다"
                row?.tool shouldBe "unknown"
                row?.status shouldBe "success"
            }
        }

        describe("extractToolCallId는") {
            it("toolCallId나 tool이 문자열이 아니면 null이다") {
                val event = ToolApprovalEventHandler.EVENT_CALL_START
                handler.extractToolCallId(event, "json 아님") shouldBe null
                handler.extractToolCallId(event, "[]") shouldBe null
                handler.extractToolCallId(event, """{"tool":"x"}""") shouldBe null
                handler.extractToolCallId(event, """{"toolCallId":"tc-1"}""") shouldBe null
                handler.extractToolCallId(event, """{"toolCallId":"tc-1","tool":""}""") shouldBe null
                handler.extractToolCallId(event, """{"toolCallId":"tc-1","tool":"x"}""") shouldBe ("tc-1" to "x")
                handler.extractToolCallId(
                    ToolApprovalEventHandler.EVENT_APPROVAL_REQUEST,
                    """{"approvalId":"0K9GVJT2C4AP1","toolCallId":"tc-2","tool":"linear.create_issue"}""",
                ) shouldBe ("tc-2" to "linear.create_issue")
            }
        }
        describe("tool_call_result 행은") {
            fun result(json: String, context: ToolContext = ToolContext.EMPTY) =
                rowOf(ToolApprovalEventHandler.EVENT_CALL_RESULT, json, context)

            fun toolRow(content: String, tool: String, status: String, refs: List<ScopeRef>? = null) =
                TurnRow.Tool(content, tool, null, status, null, refs, Instant.ofEpochMilli(1))

            it("조회 도구는 승인 row 없이 맵의 tool로 귀속된다") {
                result(
                    """{"toolCallId":"tc-read","status":"success","summary":"이슈 3건 조회됨"}""",
                    ToolContext.EMPTY.copy(tool = mapOf("tc-read" to "linear.list_issues")),
                ) shouldBe toolRow("이슈 3건 조회됨", "linear.list_issues", "success")
                verify(exactly = 0) { repository.insertIfAbsent(any()) }
            }

            // 끝났다고 화면의 글자가 바뀌면 안 된다. 도는 동안 서 있던 한 줄을 그대로 굳힌다.
            it("summary가 없으면 시작이 말한 한 줄을 쓴다") {
                result(
                    """{"toolCallId":"tc-read","status":"success"}""",
                    ToolContext.EMPTY.copy(
                        tool = mapOf("tc-read" to "notes.read"),
                        label = mapOf("tc-read" to "회의록 읽기"),
                    ),
                ) shouldBe toolRow("회의록 읽기", "notes.read", "success")
            }

            it("summary가 있으면 시작 라벨보다 결과가 이긴다") {
                result(
                    """{"toolCallId":"tc-w","status":"success","summary":"APP-1 이슈를 만들었습니다"}""",
                    ToolContext.EMPTY.copy(
                        tool = mapOf("tc-w" to "linear.create_issue"),
                        label = mapOf("tc-w" to "Linear 이슈 만들기"),
                    ),
                ) shouldBe toolRow("APP-1 이슈를 만들었습니다", "linear.create_issue", "success")
            }

            it("summary도 라벨도 없으면 status 문구로 떨어진다") {
                result("""{"toolCallId":"tc-1","status":"error"}""") shouldBe
                    toolRow("도구 실행 실패", "unknown", "error")
            }

            it("맵에 없는 toolCallId는 unknown으로 떨어진다") {
                result(
                    """{"toolCallId":"tc-미등록","status":"success"}""",
                    ToolContext.EMPTY.copy(tool = mapOf("tc-1" to "linear.create_issue")),
                ) shouldBe toolRow("도구 실행 성공", "unknown", "success")
            }

            // 흐를 때 서 있던 회의록 칩이 히스토리에서도 산다. 제목은 읽을 때 덮으므로 안 굳힌다.
            it("시작이 가리킨 곳이 refs로 굳는다") {
                val target = ScopeRef(ScopeRefKind.NOTE, "0HZX2K7M9Q4AF", "주간 배포 회의")
                result(
                    """{"toolCallId":"tc-read","status":"success"}""",
                    ToolContext.EMPTY.copy(
                        tool = mapOf("tc-read" to "notes.read"),
                        target = mapOf("tc-read" to target),
                    ),
                )?.refs shouldBe listOf(target)
            }

            it("가리킨 곳이 없으면 refs도 없다") {
                result(
                    """{"toolCallId":"tc-read","status":"success"}""",
                    ToolContext.EMPTY.copy(tool = mapOf("tc-read" to "linear.list_teams")),
                )?.refs shouldBe null
            }
        }

        describe("extractTarget은") {
            it("회의록 target을 제목 없이 id와 함께 꺼낸다") {
                handler.extractTarget(
                    ToolApprovalEventHandler.EVENT_CALL_START,
                    """{"toolCallId":"tc-1","tool":"notes.read",""" +
                        """"target":{"kind":"note","id":"0HZX2K7M9Q4AF","title":"주간 배포 회의"}}""",
                ) shouldBe ("tc-1" to ScopeRef(ScopeRefKind.NOTE, "0HZX2K7M9Q4AF", null))
            }

            // query 는 id 가 없어 링크가 안 되고, 질의 글자는 이미 라벨에 있다.
            it("질의 target은 버린다") {
                handler.extractTarget(
                    ToolApprovalEventHandler.EVENT_CALL_START,
                    """{"toolCallId":"tc-1","tool":"transcripts.search","target":{"kind":"query","title":"배포"}}""",
                ) shouldBe null
            }
        }

        describe("contextOf는") {
            // 재개 구간에는 tool_call_start 가 안 오므로 그 구간을 연 카드에서 도구 이름을 빌린다.
            it("재개 구간의 결과를 앞 구간 카드의 도구로 귀속시키고 DB를 안 본다") {
                val card = frame(
                    ToolApprovalEventHandler.EVENT_APPROVAL_REQUEST,
                    """{"approvalId":"$approvalId","toolCallId":"tc-1","tool":"linear.create_issue"}""",
                )
                val result =
                    frame(ToolApprovalEventHandler.EVENT_CALL_RESULT, """{"toolCallId":"tc-1","status":"success"}""")

                val context = handler.contextOf(chatId, listOf(card, result), listOf(result))

                handler.rowOf(chatId, { "테스트" }, result, context)?.tool shouldBe "linear.create_issue"
                verify(exactly = 0) { repository.findById(any()) }
            }
        }
    })
