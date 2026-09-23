package com.heymoa.note.presentation.ws.dto

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import tools.jackson.module.kotlin.jacksonObjectMapper

/**
 * 이 타입이 Valkey 채널을 지나게 되면서 **역직렬화도** 필요해졌다 (APP-533).
 *
 * 그런데 같은 타입이 브라우저로도 나간다. **나가는 JSON 이 한 글자라도 바뀌면 web 이 깨진다** —
 * `asyncapi.yml` 이 원본이고 거기서 코드가 생성된다. 두 번째 describe 가 그것을 붙든다.
 */
class NoteTopicMessageSerdeTest :
    DescribeSpec({
        val mapper = jacksonObjectMapper()

        describe("채널을 왕복하면") {
            it("원래 하위 타입으로 돌아온다") {
                val original: NoteTopicMessage = NoteTopicMessage.TranscriptPartial(
                    transcriptionSessionId = "0HZX2K7M9Q4AB",
                    utteranceId = "0HZX2K7M9Q4AD",
                    confirmedText = "확정",
                    pendingText = "대기",
                )

                mapper.readValue(mapper.writeValueAsBytes(original), NoteTopicMessage::class.java) shouldBe original
            }

            it("여덟 종이 전부 자기 타입으로 돌아온다") {
                // `@JsonSubTypes` 의 `name` 과 각 하위 타입의 `type` 기본값이 어긋나면 왕복이 깨지는데,
                // 그 실패는 컴파일에 안 잡히고 그 종류가 실제로 흐를 때까지 안 보인다.
                everyMessage().forEach { original ->
                    mapper.readValue(mapper.writeValueAsBytes(original), NoteTopicMessage::class.java) shouldBe original
                }
            }
        }

        describe("브라우저가 받는 JSON 은") {
            // 회의 생애 프레임은 **바뀐 상태를 같이 싣는다.** 전에는 「무언가 바뀌었다」만
            // 말해서 노트를 연 멤버 전원이 그 신호를 REST 왕복으로 번역했다.
            it("`type` 이 하나뿐이고 회의 상태 넷을 싣는다") {
                val json = mapper.readTree(
                    mapper.writeValueAsString(
                        NoteTopicMessage.RecordingStarted(transcriptionSessionId = "0HZX2K7M9Q4AB"),
                    ),
                )

                json.propertyNames().asSequence().toList() shouldBe listOf(
                    "type",
                    "transcriptionSessionId",
                    "meetingStatus",
                    "meetingStartedAt",
                    "recordedDurationMs",
                    "activeSessionStartedAt",
                )
                json["type"].asString() shouldBe "recording.started"
            }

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

            it("여덟 종의 `type` 값이 계약 그대로다") {
                everyMessage().map { it.type } shouldBe listOf(
                    "transcript.partial",
                    "transcript.final",
                    "meeting.started",
                    "meeting.ended",
                    "recording.started",
                    "recording.stopped",
                )
            }
        }
    })

/** APP-685 전의 Valkey 수신 DTO 가 알던 필드만 둔다. */
private data class LegacyMeetingMessage(val type: String, val transcriptionSessionId: String? = null)

/** 컨텍스트 분류 둘은 중첩 DTO 를 들고 있어 여기서 뺐다 — `NoteTopicEventListenerTest` 가 본다. */
private fun everyMessage(): List<NoteTopicMessage> = listOf(
    NoteTopicMessage.TranscriptPartial(
        transcriptionSessionId = "0HZX2K7M9Q4AB",
        utteranceId = "0HZX2K7M9Q4AD",
        confirmedText = "확정",
        pendingText = "대기",
    ),
    NoteTopicMessage.TranscriptFinal(
        transcriptionSessionId = "0HZX2K7M9Q4AB",
        segmentId = "0HZX2K7M9Q4AC",
        utteranceId = "0HZX2K7M9Q4AD",
        sequence = 1,
        text = "확정",
        startedAtMs = 0,
        endedAtMs = 1_000,
    ),
    NoteTopicMessage.MeetingStarted(),
    NoteTopicMessage.MeetingEnded(),
    NoteTopicMessage.RecordingStarted(transcriptionSessionId = "0HZX2K7M9Q4AB"),
    NoteTopicMessage.RecordingStopped(transcriptionSessionId = "0HZX2K7M9Q4AB"),
)
