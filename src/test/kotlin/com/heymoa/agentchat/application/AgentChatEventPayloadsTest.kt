package com.heymoa.agentchat.application

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.slf4j.LoggerFactory

/**
 * payload는 heymoa-ai가 보낸 것이라 서버가 값을 통제하지 못한다. **우리가 public edge라**
 * 여기서 안 거르면 그대로 굳어 공개 응답에 실린다 — 계약을 벗어난 형태에서 무엇이 버려지고
 * 무엇이 통과하는지를 못박는다.
 *
 * DB가 필요 없는 파싱이라 단위 테스트다. 릴레이 배선(tee가 실제로 도는가)은
 * [RelayAgentChatMessageServiceIT]가 덮는다.
 */
class AgentChatEventPayloadsTest :
    DescribeSpec({
        val payloads = AgentChatEventPayloads(jacksonObjectMapper())
        val noteId = "0HZX2K7M9Q4AF"

        lateinit var appender: ListAppender<ILoggingEvent>
        val logger = LoggerFactory.getLogger(AgentChatEventPayloads::class.java) as Logger

        beforeTest {
            appender = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(appender)
        }
        afterTest { logger.detachAppender(appender) }

        describe("생각 문장") {
            it("문자열이면 원문 그대로 돌려준다") {
                // 다듬으면 선으로 흐른 문장과 굳은 행이 달라져 문장 경계가 바뀐다.
                payloads.thinkingText("""{"text":"첫 단계 "}""") shouldBe "첫 단계 "
            }

            it("공백뿐이면 행을 만들지 않는다") {
                payloads.thinkingText("""{"text":"   "}""") shouldBe null
            }

            it("★ 문자열이 아니면 버린다") {
                // `asText()` 는 null·숫자·불리언을 "null"·"123"·"true" 로 **바꿔서** 돌려주고,
                // 그 문자열은 공백이 아니라 엔티티 불변식까지 통과한다 — 가짜 문장이 남는다.
                payloads.thinkingText("""{"text":null}""") shouldBe null
                payloads.thinkingText("""{"text":123}""") shouldBe null
                payloads.thinkingText("""{"text":true}""") shouldBe null
            }

            it("키가 없으면 버린다") {
                payloads.thinkingText("""{"messageId":"m1"}""") shouldBe null
            }

            it("JSON 이 아니어도 안 터진다") {
                payloads.thinkingText("깨진 payload") shouldBe null
            }
        }

        describe("근거") {
            it("계약대로 오면 kind 와 id 를 든다") {
                payloads.refs("""{"refs":[{"kind":"note","id":"$noteId","title":"주간 배포 회의"}]}""")
                    .shouldContainExactly(ScopeRef(ScopeRefKind.NOTE, noteId))
            }

            it("제목은 안 굳힌다") {
                // 조회할 때 재검증이 지금 제목으로 덮는다. 여기 굳히면 아무도 안 읽는 스냅샷이 남는다.
                payloads.refs("""{"refs":[{"kind":"note","id":"$noteId","title":"옛 제목"}]}""")
                    .single().title shouldBe null
            }

            it("ai 가 소문자로 내도 받는다") {
                payloads.refs("""{"refs":[{"kind":"project","id":"$noteId"}]}""")
                    .single().kind shouldBe ScopeRefKind.PROJECT
            }

            it("모르는 kind 는 버린다") {
                payloads.refs("""{"refs":[{"kind":"transcript","id":"$noteId"}]}""").shouldBeEmpty()
            }

            it("★ 숫자 id 는 13자리를 채워도 버린다") {
                // `asText()` 가 숫자를 문자열로 바꿔서 정규식을 지나간다 — 타입을 어긴 값이 굳는다.
                payloads.refs("""{"refs":[{"kind":"note","id":1234567890123}]}""").shouldBeEmpty()
            }

            it("13자리가 아닌 id 는 버린다") {
                payloads.refs("""{"refs":[{"kind":"note","id":"x"}]}""").shouldBeEmpty()
            }

            it("성한 항목만 남기고 나머지를 버린다") {
                payloads.refs(
                    """{"refs":[{"kind":"note","id":"x"},{"kind":"note","id":"$noteId"}]}""",
                ).shouldContainExactly(ScopeRef(ScopeRefKind.NOTE, noteId))
            }

            it("배열이 아니면 빈 목록이다") {
                payloads.refs("""{"refs":{"kind":"note"}}""").shouldBeEmpty()
            }

            it("키가 없으면 빈 목록이다") {
                payloads.refs("""{"messageId":"m1","content":"답"}""").shouldBeEmpty()
            }
        }

        describe("버린 것을 남긴다") {
            it("★ 항목을 버리면 WARN 이 남는다") {
                // 이것이 넓힘의 유일한 알림이라, 조용히 비우면 없어진 것과 애초에 없던 것이
                // 화면에서 같아 보인다.
                payloads.refs("""{"refs":[{"kind":"note","id":"x"}]}""")

                appender.list.single().level shouldBe Level.WARN
            }

            it("배열이 아닐 때도 WARN 이 남는다") {
                payloads.refs("""{"refs":"note"}""")

                appender.list.single().level shouldBe Level.WARN
            }

            it("★ 로그에 payload 원문을 안 싣는다") {
                // 사용자 콘텐츠와 식별자 원문이 로그로 새면 안 된다.
                payloads.refs("""{"refs":[{"kind":"note","id":"secret-looking-id"}]}""")

                appender.list.single().formattedMessage shouldNotContain "secret-looking-id"
            }

            it("★ payload 를 못 읽으면 WARN 이 남는다") {
                // 승인 3종은 `ToolApprovalEventHandler` 가 같은 자리에서 WARN 을 남긴다.
                // 한쪽만 조용하면 **관측되는 깨짐과 안 되는 깨짐이 프레임 이름으로 갈린다.**
                payloads.thinkingText("깨진 payload")

                appender.list.single().level shouldBe Level.WARN
            }

            it("성하면 아무 말도 안 남긴다") {
                payloads.refs("""{"refs":[{"kind":"note","id":"$noteId"}]}""")

                appender.list.shouldBeEmpty()
            }
        }
    })
