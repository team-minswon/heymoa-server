package com.heymoa.agentchat.application

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.ApprovalCard
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.slf4j.LoggerFactory
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.jacksonObjectMapper

/**
 * payload 는 heymoa-ai 가 보낸 것이라 서버가 값을 통제하지 못한다. 우리가 public edge 라 여기서 안
 * 거르면 그대로 굳어 공개 응답에 실린다 — 계약을 벗어난 형태에서 무엇이 버려지고 무엇이 통과하는지를 못박는다.
 */
class AgentChatEventParserTest :
    DescribeSpec({
        val parser = AgentChatEventParser(jacksonObjectMapper())
        val noteId = "0HZX2K7M9Q4AF"

        fun thinkingText(json: String) =
            (parser.parse(StreamFrame("1-0", "thinking_delta", json)) as AgentChatEvent.ThinkingDelta).text

        fun refs(json: String) =
            (parser.parse(StreamFrame("1-0", "message_end", json)) as AgentChatEvent.MessageEnd).refs

        fun <T : AgentChatEvent> parse(name: String, json: String): T {
            @Suppress("UNCHECKED_CAST")
            return parser.parse(StreamFrame("1-0", name, json)) as T
        }

        lateinit var appender: ListAppender<ILoggingEvent>
        val logger = LoggerFactory.getLogger(AgentChatEventParser::class.java) as Logger

        beforeTest {
            appender = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(appender)
        }
        afterTest { logger.detachAppender(appender) }

        describe("생각 문장") {
            it("문자열이면 원문 그대로 돌려준다") {
                // 다듬으면 선으로 흐른 문장과 굳은 행이 달라져 문장 경계가 바뀐다.
                thinkingText("""{"text":"첫 단계 "}""") shouldBe "첫 단계 "
            }

            it("공백뿐이면 행을 만들지 않는다") {
                thinkingText("""{"text":"   "}""") shouldBe null
            }

            it("문자열이 아니면 버린다") {
                thinkingText("""{"text":null}""") shouldBe null
                thinkingText("""{"text":123}""") shouldBe null
                thinkingText("""{"text":true}""") shouldBe null
            }

            it("키가 없으면 버린다") {
                thinkingText("""{"messageId":"m1"}""") shouldBe null
            }

            it("JSON 이 아니어도 안 터진다") {
                thinkingText("깨진 payload") shouldBe null
            }
        }

        describe("근거") {
            it("계약대로 오면 kind 와 id 를 든다") {
                refs("""{"refs":[{"kind":"note","id":"$noteId","title":"주간 배포 회의"}]}""")
                    .shouldContainExactly(ScopeRef(ScopeRefKind.NOTE, noteId))
            }

            it("제목은 안 굳힌다") {
                // 조회할 때 재검증이 지금 제목으로 덮는다. 여기 굳히면 아무도 안 읽는 스냅샷이 남는다.
                refs("""{"refs":[{"kind":"note","id":"$noteId","title":"옛 제목"}]}""")
                    .single().title shouldBe null
            }

            it("ai 가 소문자로 내도 받는다") {
                refs("""{"refs":[{"kind":"project","id":"$noteId"}]}""")
                    .single().kind shouldBe ScopeRefKind.PROJECT
            }

            it("모르는 kind 는 버린다") {
                refs("""{"refs":[{"kind":"transcript","id":"$noteId"}]}""").shouldBeEmpty()
            }

            it("숫자 id 는 13자리를 채워도 버린다") {
                refs("""{"refs":[{"kind":"note","id":1234567890123}]}""").shouldBeEmpty()
            }

            it("13자리가 아닌 id 는 버린다") {
                refs("""{"refs":[{"kind":"note","id":"x"}]}""").shouldBeEmpty()
            }

            it("성한 항목만 남기고 나머지를 버린다") {
                refs(
                    """{"refs":[{"kind":"note","id":"x"},{"kind":"note","id":"$noteId"}]}""",
                ).shouldContainExactly(ScopeRef(ScopeRefKind.NOTE, noteId))
            }

            it("배열이 아니면 빈 목록이다") {
                refs("""{"refs":{"kind":"note"}}""").shouldBeEmpty()
            }

            it("키가 없으면 빈 목록이다") {
                refs("""{"messageId":"m1","content":"답"}""").shouldBeEmpty()
            }
        }

        describe("도구 프레임") {
            listOf(
                "숫자" to """{"approvalId":"0K9GVJT2C4AP2","tool":42}""",
                "객체" to """{"approvalId":"0K9GVJT2C4AP2","tool":{"name":"x"}}""",
                "배열" to """{"approvalId":"0K9GVJT2C4AP2","tool":["x"]}""",
                "null" to """{"approvalId":"0K9GVJT2C4AP2","tool":null}""",
                "빈 문자열" to """{"approvalId":"0K9GVJT2C4AP2","tool":""}""",
                "공백만" to """{"approvalId":"0K9GVJT2C4AP2","tool":"   "}""",
            ).forEach { (what, json) ->
                it("tool 이 $what 이면 없는 것으로 읽는다") {
                    parse<AgentChatEvent.ApprovalRequest>("tool_approval_request", json).tool shouldBe null
                }
            }

            listOf("[]", """[{"approvalId":"0K9GVJT2C4AP2"}]""", "5", "json 아님").forEach { json ->
                it("payload 가 객체가 아니면 필드가 전부 비어 있다: $json") {
                    parse<AgentChatEvent.ApprovalRequest>("tool_approval_request", json) shouldBe
                        AgentChatEvent.ApprovalRequest(
                            StreamFrame("1-0", "tool_approval_request", json),
                            null,
                            null,
                            null,
                            null,
                        )
                }
            }

            listOf("PENDING", "RESOLVING", "EXPIRED", "YES").forEach { decision ->
                it("확정 결정이 아닌 decision 은 버린다: $decision") {
                    parse<AgentChatEvent.ApprovalResolved>(
                        "tool_approval_resolved",
                        """{"approvalId":"0K9GVJT2C4AP2","decision":"$decision"}""",
                    ).decision shouldBe null
                }
            }

            it("숫자 toolCallId 는 문자열로 바꾸지 않는다") {
                parse<AgentChatEvent.CallResult>("tool_call_result", """{"status":"success","toolCallId":7}""")
                    .toolCallId shouldBe null
            }

            it("시작 프레임은 인자를 해석하지 않고 문자열로 든다") {
                parse<AgentChatEvent.ToolCallStart>(
                    "tool_call_start",
                    """{"toolCallId":"tc-1","tool":"linear.create_issue","args":{"title":"배포"}}""",
                ).args shouldBe """{"title":"배포"}"""
            }

            it("회의록 target 은 제목 없이 id 와 함께 꺼낸다") {
                parse<AgentChatEvent.ToolCallStart>(
                    "tool_call_start",
                    """{"toolCallId":"tc-1","tool":"notes.read",""" +
                        """"target":{"kind":"note","id":"$noteId","title":"주간 배포 회의"}}""",
                ).target shouldBe ScopeRef(ScopeRefKind.NOTE, noteId, null)
            }

            it("질의 target 은 버린다") {
                parse<AgentChatEvent.ToolCallStart>(
                    "tool_call_start",
                    """{"toolCallId":"tc-1","tool":"transcripts.search","target":{"kind":"query","title":"배포"}}""",
                ).target shouldBe null
            }
        }

        describe("버린 것을 남긴다") {
            it("항목을 버리면 WARN 이 남는다") {
                // 이것이 넓힘의 유일한 알림이라, 조용히 비우면 없어진 것과 애초에 없던 것이
                // 화면에서 같아 보인다.
                refs("""{"refs":[{"kind":"note","id":"x"}]}""")

                appender.list.single().level shouldBe Level.WARN
            }

            it("배열이 아닐 때도 WARN 이 남는다") {
                refs("""{"refs":"note"}""")

                appender.list.single().level shouldBe Level.WARN
            }

            it("로그에 payload 원문을 안 싣는다") {
                // 사용자 콘텐츠와 식별자 원문이 로그로 새면 안 된다.
                refs("""{"refs":[{"kind":"note","id":"secret-looking-id"}]}""")

                appender.list.single().formattedMessage shouldNotContain "secret-looking-id"
            }

            it("payload 를 못 읽으면 WARN 이 남는다") {
                thinkingText("깨진 payload")

                appender.list.single().level shouldBe Level.WARN
            }

            it("성하면 아무 말도 안 남긴다") {
                refs("""{"refs":[{"kind":"note","id":"$noteId"}]}""")

                appender.list.shouldBeEmpty()
            }
        }
        describe("승인 카드 내용") {
            fun request(card: String) = parse<AgentChatEvent.ApprovalRequest>(
                "tool_approval_request",
                """{"approvalId":"A","toolCallId":"tc","tool":"t","summary":"요약","card":$card}""",
            )

            it("아는 키만 옮기고 모르는 키는 버린다") {
                request(
                    """{"title":"제목","target":"팀","warning":"주의","fields":[{"label":"이름","value":"값","x":1},""" +
                        """{"label":"라벨","added":["a"],"removed":["b"],"kept":[]}],""" +
                        """"body":{"label":"본문","text":"글"},""" +
                        """"items":[{"title":"항목","target":"대상",""" +
                        """"fields":[{"label":"l","before":"1","after":"2"}]}],"extra":true}""",
                ).card shouldBe ApprovalCard(
                    title = "제목",
                    target = "팀",
                    warning = "주의",
                    fields = listOf(
                        ApprovalCard.Field("이름", value = "값"),
                        ApprovalCard.Field("라벨", added = listOf("a"), removed = listOf("b"), kept = emptyList()),
                    ),
                    body = ApprovalCard.Body("본문", "글"),
                    items = listOf(
                        ApprovalCard.Item("항목", "대상", listOf(ApprovalCard.Field("l", before = "1", after = "2"))),
                    ),
                )
                appender.list.shouldBeEmpty()
            }

            it("ai 가 내는 모든 승인 카드 예시가 빠짐없이 그대로 읽힌다") {
                // docs `contracts/examples/approval-cards.json` 의 사본이다. ai·web 이 같은 파일로 생성·렌더를 맞춘다
                val mapper = jacksonObjectMapper()
                val examples = mapper.readTree(
                    checkNotNull(javaClass.getResource("/contracts/approval-cards.json")).readText(),
                )

                examples.forEach { example: JsonNode ->
                    val card = request(example["card"].toString()).card
                    withoutNulls(mapper.valueToTree(card)) shouldBe example["card"]
                }
                appender.list.shouldBeEmpty()
            }

            it("카드가 없으면 아무 말 없이 null 이다") {
                parse<AgentChatEvent.ApprovalRequest>(
                    "tool_approval_request",
                    """{"approvalId":"A","toolCallId":"tc","tool":"t"}""",
                ).card shouldBe null
                appender.list.shouldBeEmpty()
            }

            it("모양이 계약 밖이면 카드만 버리고 나머지는 그대로 읽으며 내용 없이 사유만 남긴다") {
                listOf(
                    """"비밀 제목"""",
                    """{"fields":[]}""",
                    """{"title":"비밀 제목","fields":"x"}""",
                    """{"title":"비밀 제목","fields":[{"value":"v"}]}""",
                    """{"title":"비밀 제목","fields":[],"warning":3}""",
                    """{"title":"비밀 제목","fields":[],"body":{"label":"l"}}""",
                    """{"title":"비밀 제목","fields":[{"label":"l","added":[1]}]}""",
                    """{"title":"비밀 제목","fields":[],"items":[{"title":"t"}]}""",
                ).forEach {
                    val event = request(it)
                    event.card shouldBe null
                    event.approvalId shouldBe "A"
                    event.summary shouldBe "요약"
                }

                appender.list.map { it.level }.distinct() shouldContainExactly listOf(Level.WARN)
                appender.list.forEach {
                    it.formattedMessage shouldContain "reason=invalid_card"
                    it.formattedMessage shouldNotContain "비밀 제목"
                }
            }
        }

        describe("모르는 필드") {
            it("message_start 의 profile 은 정산이 읽지 않고 실패하지도 않는다") {
                val event = parser.parse(
                    StreamFrame("1-0", "message_start", """{"messageId":"m","profile":{"key":"pm","label":"PM"}}"""),
                )

                (event is AgentChatEvent.Other) shouldBe true
                appender.list.shouldBeEmpty()
            }
        }
    })

/** 직렬화된 카드에서 값이 없는 칸을 지운다. 계약은 없는 칸을 생략하고 server 응답 객체는 null 로 둔다. */
private fun withoutNulls(node: JsonNode): JsonNode = when (node) {
    is ObjectNode -> node.deepCopy().also { copy ->
        node.propertyNames().forEach { name ->
            if (node[name].isNull) copy.remove(name) else copy.set(name, withoutNulls(node[name]))
        }
    }

    is ArrayNode -> node.deepCopy().also { copy -> node.forEachIndexed { i, each -> copy.set(i, withoutNulls(each)) } }

    else -> node
}
