package com.heymoa.note.presentation.ws

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.note.application.event.NoteChatLockEvent
import com.heymoa.note.application.event.NoteChatStreamEvent
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

class NoteTopicEventListenerTest :
    DescribeSpec({
        val mapper = NoteTopicMessageMapper(jacksonObjectMapper())

        describe("노트 토픽 메시지로 변환하면") {
            it("전사 final과 recording session 식별자를 유지한다") {
                mapper.from(
                    NoteTranscriptFinalEvent(
                        NOTE_ID,
                        SESSION_ID,
                        SEGMENT_ID,
                        UTTERANCE_ID,
                        1,
                        "확정",
                        0,
                        1_000,
                    ),
                ) shouldBe NoteTopicMessage.TranscriptFinal(
                    transcriptionSessionId = SESSION_ID,
                    segmentId = SEGMENT_ID,
                    utteranceId = UTTERANCE_ID,
                    sequence = 1,
                    text = "확정",
                    startedAtMs = 0,
                    endedAtMs = 1_000,
                )
                mapper.from(NoteRecordingStartedEvent(NOTE_ID, SESSION_ID)) shouldBe
                    NoteTopicMessage.RecordingStarted(transcriptionSessionId = SESSION_ID)
            }

            it("챗 token과 message_end JSON을 타입 메시지로 바꾼다") {
                mapper.from(NoteChatStreamEvent(NOTE_ID, "token", """{"delta":"안"}""")) shouldBe
                    NoteTopicMessage.ChatToken(delta = "안")
                mapper.from(
                    NoteChatStreamEvent(
                        NOTE_ID,
                        "message_end",
                        """{"messageId":"m1","content":"안녕하세요"}""",
                    ),
                ) shouldBe NoteTopicMessage.ChatMessageEnd("chat.message_end", "m1", "안녕하세요")
            }

            it("잠금 해제를 nullable 사용자로 표현한다") {
                mapper.from(NoteChatLockEvent(NOTE_ID, CHAT_ID, null)) shouldBe
                    NoteTopicMessage.ChatLock(chatId = CHAT_ID, locked = false, lockedByUserId = null)
            }
        }

        describe("토픽으로 발행하면") {
            it("노트 destination으로 보내고 발행 실패를 원래 흐름에 전파하지 않는다") {
                val messagingTemplate = mockk<SimpMessagingTemplate>()
                every { messagingTemplate.convertAndSend(any<String>(), any<Any>()) } just Runs
                val listener = NoteTopicEventListener(messagingTemplate, mapper)

                listener.publish(NoteMeetingEndedEvent(NOTE_ID))

                verify(exactly = 1) {
                    messagingTemplate.convertAndSend("/topic/notes/$NOTE_ID", NoteTopicMessage.MeetingEnded())
                }

                every { messagingTemplate.convertAndSend(any<String>(), any<Any>()) } throws
                    IllegalStateException("broker down")
                listener.publish(NoteMeetingEndedEvent(NOTE_ID))
            }

            it("AFTER_COMMIT이며 트랜잭션 없는 실시간 이벤트도 받는다") {
                val annotation = NoteTopicEventListener::class.java
                    .getDeclaredMethod("publish", com.heymoa.note.application.event.NoteTopicEvent::class.java)
                    .getAnnotation(TransactionalEventListener::class.java)

                annotation.phase shouldBe TransactionPhase.AFTER_COMMIT
                annotation.fallbackExecution shouldBe true
            }
        }
    }) {
    companion object {
        private const val NOTE_ID = "0HZX2K7M9Q4AA"
        private const val SESSION_ID = "0HZX2K7M9Q4AB"
        private const val SEGMENT_ID = "0HZX2K7M9Q4AC"
        private const val UTTERANCE_ID = "0HZX2K7M9Q4AD"
        private const val CHAT_ID = "0HZX2K7M9Q4AE"
    }
}
