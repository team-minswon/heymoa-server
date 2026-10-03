package com.heymoa.agentchat.infra.redis

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.AgentChatFrames
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.fixture.TurnStreams
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import java.util.UUID

class AgentChatStreamReaderIT(private val reader: AgentChatStreamReader, private val streams: TurnStreams) :
    AbstractIntegrationTest() {
    private fun turnId() = TestTsid.of(UUID.randomUUID().toString())

    private fun three(turnId: String): List<String> = streams.xadd(
        turnId,
        AgentChatFrames.messageStart(),
        AgentChatFrames.token("안"),
        AgentChatFrames.messageEnd("안녕"),
    )

    @Test
    fun `after 가 없으면 처음부터 순서대로 준다`() {
        val turnId = turnId()
        val ids = three(turnId)

        val frames = reader.range(turnId, after = null)

        assertThat(frames.map { it.id }).isEqualTo(ids)
        assertThat(frames.map { it.name }).containsExactly("message_start", "token", "message_end")
        assertThat(frames[1].data).isEqualTo("""{"delta":"안"}""")
    }

    /** **배타다.** 포함이면 브라우저가 마지막으로 본 프레임을 재접속마다 한 번 더 받는다. */
    @Test
    fun `after 는 그 id 를 빼고 그 뒤부터 준다`() {
        val turnId = turnId()
        val ids = three(turnId)

        assertThat(reader.range(turnId, after = ids[1]).map { it.id }).containsExactly(ids[2])
        assertThat(reader.range(turnId, after = ids[2])).isEmpty()
    }

    @Test
    fun `count 만큼만 준다`() {
        val turnId = turnId()
        val ids = three(turnId)

        assertThat(reader.range(turnId, after = null, count = 2).map { it.id }).isEqualTo(ids.take(2))
    }

    @Test
    fun `키가 없으면 빈 목록이다`() {
        assertThat(reader.range(turnId(), after = null)).isEmpty()
        assertThat(reader.readAll(turnId())).isEmpty()
    }

    @Test
    fun `readAll 은 상한 없이 전부 준다`() {
        val turnId = turnId()
        repeat(300) { streams.xadd(turnId, AgentChatFrames.token("$it")) }

        assertThat(reader.readAll(turnId)).hasSize(300)
    }

    @Test
    fun `tail 은 마지막 하나이고 키가 없으면 null 이다`() {
        val turnId = turnId()
        val ids = three(turnId)

        assertThat(reader.tail(turnId)?.id).isEqualTo(ids[2])
        assertThat(reader.tail(turnId())).isNull()
    }

    @Test
    fun `exists 는 키의 존재다`() {
        val turnId = turnId()
        assertThat(reader.exists(turnId)).isFalse()

        streams.xadd(turnId, AgentChatFrames.token("안"))

        assertThat(reader.exists(turnId)).isTrue()
    }

    /** 계약 밖 엔트리 하나가 리더를 죽이면 그 턴의 나머지 프레임이 전부 안 흐른다. */
    @Test
    fun `event 나 data 가 없는 엔트리는 버리고 나머지를 준다`() {
        val turnId = turnId()
        streams.xadd(turnId, AgentChatFrames.token("앞"))
        streams.xaddRaw(turnId, mapOf("data" to "{}"))
        streams.xaddRaw(turnId, mapOf("event" to "token"))
        streams.xadd(turnId, AgentChatFrames.token("뒤"))

        assertThat(reader.readAll(turnId).map { it.data }).containsExactly("""{"delta":"앞"}""", """{"delta":"뒤"}""")
    }

    /** 정산·재생·펌프가 같은 엔트리를 되읽는다. 읽을 때마다 WARN 을 찍으면 한 엔트리가 줄을 계속 만든다. */
    @Test
    fun `같은 계약 밖 엔트리는 몇 번을 읽어도 WARN 한 줄이다`() {
        val turnId = turnId()
        streams.xaddRaw(turnId, mapOf("data" to "{}"))
        val logger = LoggerFactory.getLogger(AgentChatStreamReader::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            repeat(3) { reader.readAll(turnId) }
        } finally {
            logger.detachAppender(appender)
        }

        assertThat(appender.list).hasSize(1)
        assertThat(appender.list.single().formattedMessage).contains("recordId=")
    }

    /** 삼키지 않는다. 부르는 쪽이 자기 실패 모드로 접는다. */
    @Test
    fun `Redis 예외는 그대로 올라온다`() {
        val turnId = turnId()
        streams.corrupt(turnId)

        assertThatThrownBy { reader.range(turnId, after = null) }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { reader.tail(turnId) }.isInstanceOf(DataAccessException::class.java)
    }
}
