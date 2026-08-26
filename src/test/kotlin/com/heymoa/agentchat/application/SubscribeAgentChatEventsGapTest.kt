package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.AgentChatEventReplay
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.infra.AgentChatMetrics
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/**
 * ★ **읽기와 구독 사이의 틈에서 프레임이 새지 않는가.**
 *
 * 설계는 「①구독 → ②읽기 순서가 **유일한** 방어」라고 적었는데, **실측해 보니 방어가 둘이다.**
 * 순서만 뒤집어서는 안 샌다 — `ChatBuffer.attach` 가 링을 재생하기 때문이다
 * (`events.drop(replayFrom).forEach { offer(it) }`). `flushPending` 이 비우는 것은 `pending`
 * 이고 링(`events`)은 그대로 남는다.
 *
 * 그래서 이 검사가 못 박는 것은 **순서가 아니라 결과**다 — 「읽은 뒤 구독하기 전에 발행되고
 * 로그로 굳은 프레임도 구독이 받는다」. 순서와 링 재생 **둘 중 하나만 깨져도** 여전히
 * 안전하지만, **둘 다 깨지면 그 프레임은 오류 없이 사라진다.** 브라우저는 「그 사이엔
 * 아무것도 없었다」로 읽는다.
 *
 * 실제 누출 창은 설계가 말한 것보다 좁다 — 링이 512개로 넘치거나 그 틈에 종료 프레임이 와서
 * `replayFrom` 이 밀려야 한다. 그래도 무증상 유실이라 여기서 못 박는다.
 *
 * Spring 컨텍스트가 필요 없다 — 목 셋과 **진짜 버퍼** 하나면 결정적으로 재현된다.
 */
class SubscribeAgentChatEventsGapTest {
    private val chatId = "0HZX2K7M9Q4AB"
    private val userId = "0HZX2K7M9Q4AC"

    @Test
    fun `읽는 사이에 발행되고 굳은 프레임도 구독으로 들어온다`() {
        val access = mockk<AgentChatAccessHandler>(relaxed = true)

        val buffer = AgentChatEventBuffer(
            Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC),
            AgentChatMetrics(mockk(relaxed = true), mockk(relaxed = true)),
        )

        val turnRepository = mockk<AgentChatTurnRepository>()
        every { turnRepository.findLiveByChatId(chatId) } returns mockk<AgentChatTurn>(relaxed = true)

        // ★ **읽는 도중에 프레임 하나가 발행된다.** 구독이 먼저 붙어 있으면 큐가 받는다.
        //    순서가 뒤집혀 있으면 아무도 안 받는다.
        // **딱 한 번만 발행한다.** `readAfter` 가 몇 번 불리는지에 안 흔들려야 한다 —
        // 두 번 불리면 순서가 뒤집혀도 둘째 프레임이 (이미 붙은) 구독으로 들어와
        // 검사가 거짓 초록이 된다.
        var published = false
        val eventLog = mockk<AgentChatEventLog>()
        every { eventLog.readAfter(chatId, 100L) } answers {
            if (!published) {
                published = true
                buffer.publish(chatId, "token", """{"delta":"틈"}""") { 121L }
                // ★ **그리고 로그로 굳는다.** 링만 보면 `attach` 가 재생해 주므로 순서가
                // 뒤집혀도 안 샌다 — 새는 것은 **굳어서 링을 떠난 뒤**다. 릴레이가 실제로
                // 하는 일이 이것이고(발행 → 플러시), 그 창이 이 검사가 지키는 자리다.
                buffer.flushPending(chatId) { }
            }
            AgentChatEventReplay(events = emptyList(), floor = 0L)
        }

        val stream = SubscribeAgentChatEventsService(access, buffer, eventLog, turnRepository)
            .invoke(userId, chatId, 100L)

        val leaked: AgentChatEvent? = stream.subscription.poll(Duration.ofMillis(200))
        stream.subscription.close()

        assertThat(leaked)
            .describedAs("읽는 사이에 발행된 프레임이 새면 브라우저는 그 사이가 비었다고 읽는다")
            .isNotNull
    }
}
