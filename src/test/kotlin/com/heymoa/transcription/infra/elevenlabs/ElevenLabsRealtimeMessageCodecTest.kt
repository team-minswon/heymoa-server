package com.heymoa.transcription.infra.elevenlabs

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.util.Base64

class ElevenLabsRealtimeMessageCodecTest :
    DescribeSpec({
        val objectMapper = jacksonObjectMapper()
        val codec = ElevenLabsRealtimeMessageCodec(objectMapper)

        describe("오디오 프레임을 인코딩하면") {
            it("input_audio_chunk에 base64 오디오와 sample_rate를 담는다") {
                val audio = byteArrayOf(1, 2, 3, 4)

                val json = objectMapper.readTree(codec.inputAudio(audio))

                json.get("message_type").asText() shouldBe "input_audio_chunk"
                json.get("audio_base_64").asText() shouldBe Base64.getEncoder().encodeToString(audio)
                json.get("commit").asBoolean() shouldBe false
                json.get("sample_rate").asInt() shouldBe ElevenLabsRealtimeMessageCodec.SAMPLE_RATE
            }

            it("commit은 빈 오디오와 commit=true를 담는다") {
                val json = objectMapper.readTree(codec.commit())

                json.get("audio_base_64").asText() shouldBe ""
                json.get("commit").asBoolean() shouldBe true
            }
        }

        describe("메시지를 디코딩하면") {
            it("session_started를 config와 함께 해석한다") {
                val payload = """
                    {"message_type":"session_started","session_id":"sess-1",
                     "config":{"model_id":"scribe","audio_format":"pcm","sample_rate":24000,
                     "include_timestamps":true,"commit_strategy":"vad","vad_commit_strategy":true}}
                """.trimIndent()

                val event = codec.decode(payload)
                    .shouldBeInstanceOf<ElevenLabsRealtimeTranscriptionEvent.SessionStarted>()

                event.sessionId shouldBe "sess-1"
                event.config.modelId shouldBe "scribe"
                event.config.sampleRate shouldBe 24000
                event.config.includeTimestamps shouldBe true
            }

            it("partial/committed/timestamps 전사 이벤트를 해석한다") {
                codec.decode("""{"message_type":"partial_transcript","text":"안녕"}""")
                    .shouldBeInstanceOf<ElevenLabsRealtimeTranscriptionEvent.Partial>()
                    .text shouldBe "안녕"
                codec.decode("""{"message_type":"committed_transcript","text":"확정"}""")
                    .shouldBeInstanceOf<ElevenLabsRealtimeTranscriptionEvent.Committed>()
                codec.decode("""{"message_type":"committed_transcript_with_timestamps","text":"확정"}""")
                    .shouldBeInstanceOf<ElevenLabsRealtimeTranscriptionEvent.CommittedWithTimestamps>()
            }

            it("에러 타입을 Error 이벤트로 해석한다") {
                val event = codec.decode("""{"message_type":"auth_error","error":"잘못된 키"}""")
                    .shouldBeInstanceOf<ElevenLabsRealtimeTranscriptionEvent.Error>()

                event.code shouldBe "auth_error"
                event.message shouldBe "잘못된 키"
            }

            it("사용하지 않는 타입은 null로 무시한다") {
                codec.decode("""{"message_type":"vad_score","score":0.9}""").shouldBeNull()
            }

            it("JSON이 아니면 프로토콜 예외를 던진다") {
                shouldThrow<ElevenLabsRealtimeTranscriptionException.Protocol> { codec.decode("not-json{") }
            }

            it("필수 문자열이 없으면 프로토콜 예외를 던진다") {
                shouldThrow<ElevenLabsRealtimeTranscriptionException.Protocol> {
                    codec.decode("""{"message_type":"partial_transcript"}""")
                }
            }

            it("session_started에 config 객체가 없으면 프로토콜 예외를 던진다") {
                shouldThrow<ElevenLabsRealtimeTranscriptionException.Protocol> {
                    codec.decode("""{"message_type":"session_started","session_id":"sess-1"}""")
                }
            }

            it("config 선택 필드 형식이 틀리면 프로토콜 예외를 던진다") {
                val payload = """
                    {"message_type":"session_started","session_id":"sess-1",
                     "config":{"sample_rate":"빠름"}}
                """.trimIndent()

                shouldThrow<ElevenLabsRealtimeTranscriptionException.Protocol> { codec.decode(payload) }
            }
        }
    })
