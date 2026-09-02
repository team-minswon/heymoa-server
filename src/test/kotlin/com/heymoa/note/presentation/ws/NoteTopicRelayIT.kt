package com.heymoa.note.presentation.ws

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.ws.RecordingBrokerChannel
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.UUID

/**
 * **팬아웃이 JVM 을 벗어났는지**를 본다. 2대가 되면 STOMP simple broker 의 구독자 목록이 각
 * JVM 안에만 있어서 `/topic/notes/{id}` 가 자기 JVM 에 붙은 절반에게만 닿는다 (APP-533).
 *
 * 목을 만들지 않는다 — **자가 수신은 실물이 아니면 존재조차 모른다.** 발행부터 브로커까지
 * 전 구간이 진짜다(진짜 Valkey · 진짜 리스너 · 진짜 `SimpMessagingTemplate`). 브로커로
 * 나가는 것만 [RecordingBrokerChannel] 이 인터셉터로 엿본다.
 */
class NoteTopicRelayIT(
    private val relay: NoteTopicRelay,
    private val recorded: RecordingBrokerChannel,
    private val objectMapper: ObjectMapper,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun clearRecorded() = recorded.reset()

    @Test
    fun `발행한 인스턴스가 자기 것을 구독으로 되받는다`() {
        val noteId = UUID.randomUUID().toString()

        relay.publish(noteId, NoteTopicMessage.MeetingStarted())

        assertThat(recorded.awaitAtLeast(destination(noteId), 1))
            .`as`("로컬 지름길이 없으므로 발행자도 구독으로 되받아야 한다")
            .isTrue()
        assertThat(messages(noteId)).containsExactly(NoteTopicMessage.MeetingStarted())
    }

    @Test
    fun `프레임이 두 번 오지 않는다`() {
        val noteId = UUID.randomUUID().toString()

        relay.publish(noteId, NoteTopicMessage.MeetingEnded())
        assertThat(recorded.awaitAtLeast(destination(noteId), 1)).isTrue()
        // 로컬 배달을 안 지우고 **더했으면** 여기서 둘이 된다. 화면에서는 오류로 안 보인다.
        Thread.sleep(DUPLICATE_WINDOW_MILLIS)

        assertThat(messages(noteId)).hasSize(1)
    }

    @Test
    fun `배달 순서가 발행 순서와 같다`() {
        val noteId = UUID.randomUUID().toString()

        (1L..FRAME_COUNT).forEach { relay.publish(noteId, transcriptFinal(it)) }

        assertThat(recorded.awaitAtLeast(destination(noteId), FRAME_COUNT.toInt(), Duration.ofSeconds(10))).isTrue()
        assertThat(messages(noteId).map { (it as NoteTopicMessage.TranscriptFinal).sequence })
            .`as`("리스너에 풀을 물리면 여기서 뒤집힌다 — 화면 글자가 뒤로 가는 증상이다")
            .isEqualTo((1L..FRAME_COUNT).toList())
    }

    @Test
    fun `다른 노트의 프레임은 안 섞인다`() {
        val mine = UUID.randomUUID().toString()
        val other = UUID.randomUUID().toString()

        relay.publish(other, NoteTopicMessage.MeetingStarted())
        assertThat(recorded.awaitAtLeast(destination(other), 1)).isTrue()

        assertThat(messages(mine)).isEmpty()
    }

    private fun destination(noteId: String) = "/topic/notes/$noteId"

    private fun messages(noteId: String): List<NoteTopicMessage> =
        recorded.on(destination(noteId)).map { objectMapper.readValue(it, NoteTopicMessage::class.java) }

    private fun transcriptFinal(sequence: Long) = NoteTopicMessage.TranscriptFinal(
        transcriptionSessionId = "session",
        segmentId = "segment-$sequence",
        utteranceId = "utterance",
        sequence = sequence,
        text = "$sequence",
        startedAtMs = sequence,
        endedAtMs = sequence + 1,
    )

    private companion object {
        const val FRAME_COUNT = 30L
        const val DUPLICATE_WINDOW_MILLIS = 300L
    }
}
