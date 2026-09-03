package com.heymoa.agentchat.infra.redis

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.AgentChatFrames
import com.heymoa.support.fixture.Frame
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.fixture.TurnStreams
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.UUID

class AgentChatStreamWriterIT(private val writer: AgentChatStreamWriter, private val streams: TurnStreams) :
    AbstractIntegrationTest() {
    private fun turnId() = TestTsid.of(UUID.randomUUID().toString())

    @Test
    fun `프레임을 붙이고 entry id 를 돌려주며 TTL 을 건다`() {
        val turnId = turnId()

        val id = writer.append(turnId, "turn_failed", """{"turnId":"$turnId"}""")

        assertThat(id).matches("\\d+-\\d+")
        assertThat(streams.frames(turnId)).containsExactly(Frame("turn_failed", """{"turnId":"$turnId"}"""))
        assertThat(streams.ttlSeconds(turnId)).isBetween(1, AgentChatStreamKeys.TTL.seconds)
    }

    /** `XADD` 는 TTL 을 안 갱신한다(실측). 매번 `EXPIRE` 를 같이 보내야 종료 프레임까지 살아 있다. */
    @Test
    fun `ai 가 쓴 스트림 뒤에 붙여도 TTL 이 다시 걸린다`() {
        val turnId = turnId()
        streams.xadd(turnId, AgentChatFrames.token("안"))
        assertThat(streams.ttlSeconds(turnId)).isEqualTo(-1)

        writer.append(turnId, "turn_cancelled", """{"turnId":"$turnId"}""")

        assertThat(streams.names(turnId)).containsExactly("token", "turn_cancelled")
        assertThat(streams.ttlSeconds(turnId)).isBetween(1, AgentChatStreamKeys.TTL.seconds)
    }

    @Test
    fun `취소 키를 TTL 과 함께 세운다`() {
        val turnId = turnId()

        writer.markCancelled(turnId)

        assertThat(streams.cancelRequested(turnId)).isTrue()
        assertThat(streams.cancelTtlSeconds(turnId)).isBetween(1, AgentChatStreamKeys.TTL.seconds)
    }
}
