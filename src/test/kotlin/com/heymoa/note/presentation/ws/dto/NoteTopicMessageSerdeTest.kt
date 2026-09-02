package com.heymoa.note.presentation.ws.dto

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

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
            it("`type` 이 하나뿐이고 필드가 안 늘어난다") {
                val json = mapper.readTree(
                    mapper.writeValueAsString(
                        NoteTopicMessage.RecordingStarted(transcriptionSessionId = "0HZX2K7M9Q4AB"),
                    ),
                )

                json.fieldNames().asSequence().toList() shouldBe listOf("type", "transcriptionSessionId")
                json["type"].asText() shouldBe "recording.started"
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
