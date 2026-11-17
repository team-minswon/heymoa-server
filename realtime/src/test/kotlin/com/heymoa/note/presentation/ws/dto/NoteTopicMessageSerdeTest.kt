package com.heymoa.note.presentation.ws.dto

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import tools.jackson.module.kotlin.jacksonObjectMapper

class NoteTopicMessageSerdeTest :
    DescribeSpec({
        val mapper = jacksonObjectMapper()

        describe("브라우저가 받는 JSON 은") {
            it("회의 상태가 없는 옛 JSON 도 읽힌다") {
                val old = """{"type":"recording.stopped","transcriptionSessionId":"0HZX2K7M9Q4AB"}"""

                val message = mapper.readValue(old, NoteTopicMessage::class.java)

                message.shouldBeInstanceOf<NoteTopicMessage.RecordingStopped>()
                message.transcriptionSessionId shouldBe "0HZX2K7M9Q4AB"
            }

            it("새 회의 상태 필드를 실은 네 이벤트를 구 버전 타입도 읽는다") {
                listOf(
                    NoteTopicMessage.MeetingStarted(),
                    NoteTopicMessage.MeetingEnded(),
                    NoteTopicMessage.RecordingStarted(transcriptionSessionId = "0HZX2K7M9Q4AB"),
                    NoteTopicMessage.RecordingStopped(transcriptionSessionId = "0HZX2K7M9Q4AB"),
                ).forEach { current ->
                    val legacy = mapper.readValue(
                        mapper.writeValueAsString(current),
                        LegacyMeetingMessage::class.java,
                    )
                    legacy.type shouldBe current.type
                    if (current is NoteTopicMessage.RecordingStarted) {
                        legacy.transcriptionSessionId shouldBe current.transcriptionSessionId
                    }
                    if (current is NoteTopicMessage.RecordingStopped) {
                        legacy.transcriptionSessionId shouldBe current.transcriptionSessionId
                    }
                }
            }
        }
    })

private data class LegacyMeetingMessage(val type: String, val transcriptionSessionId: String? = null)
