package com.heymoa.note.presentation.ws.dto

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import tools.jackson.module.kotlin.jacksonObjectMapper

/**
 * 이 타입이 Valkey 채널을 지나게 되면서 **역직렬화도** 필요해졌다 (APP-533).
 *
 * 나가는 JSON 의 글자와 왕복은 `NoteTopicMessageWireFixtureTest` 가 고정 파일로 붙든다. 여기는 롤링 배포 중
 * 신구 버전이 서로의 JSON 을 읽는 호환만 본다.
 */
class NoteTopicMessageSerdeTest :
    DescribeSpec({
        val mapper = jacksonObjectMapper()

        describe("브라우저가 받는 JSON 은") {
            // **새 필드에는 기본값이 있어야 한다.** 이 타입은 Valkey 채널을 지나 다른 인스턴스가
            // 되읽는데, 롤링 배포 중에는 구 버전이 실어 보낸 JSON 을 신 버전이 읽는 창이 반드시
            // 생긴다. 기본값이 없으면 그 창에서 배달이 통째로 실패하고, 구독자는 warn 한 줄만
            // 남긴 채 그 노트의 실시간이 조용히 멈춘다.
            it("회의 상태가 없는 옛 JSON 도 읽힌다") {
                val old = """{"type":"recording.stopped","transcriptionSessionId":"0HZX2K7M9Q4AB"}"""

                val message = mapper.readValue(old, NoteTopicMessage::class.java)

                message.shouldBeInstanceOf<NoteTopicMessage.RecordingStopped>()
                message.transcriptionSessionId shouldBe "0HZX2K7M9Q4AB"
            }

            it("새 회의 상태 필드를 실은 네 이벤트를 구 버전 타입도 읽는다") {
                // 롤링 배포에서는 새 인스턴스가 Valkey 에 쓴 프레임을 구 인스턴스도 받는다.
                // 구 타입에는 상태 넷이 없었다. Jackson 의 모르는 필드 처리 기본값이
                // 바뀌면 그 인스턴스에 붙은 구독자에게만 이벤트가 사라진다.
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

/** APP-685 전의 Valkey 수신 DTO 가 알던 필드만 둔다. */
private data class LegacyMeetingMessage(val type: String, val transcriptionSessionId: String? = null)

