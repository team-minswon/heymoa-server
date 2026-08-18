package com.heymoa.transcription.infra.soniox

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

class SonioxRealtimeMessageCodecTest :
    DescribeSpec({
        val codec = SonioxRealtimeMessageCodec(jacksonObjectMapper())

        describe("Soniox 메시지 해석은") {
            it("확정 토큰과 비확정 토큰을 갈라 읽는다") {
                val event = codec.decode(
                    """
                    {"tokens":[
                      {"text":"오늘","start_ms":0,"end_ms":400,"is_final":true,"confidence":0.98},
                      {"text":" 배포","start_ms":400,"end_ms":900,"is_final":false}
                    ]}
                    """.trimIndent(),
                )

                val tokens = (event as SonioxRealtimeTranscriptionEvent.Tokens).tokens
                tokens.map { it.isFinal } shouldBe listOf(true, false)
                tokens[0].endMs shouldBe 400
                tokens[0].confidence shouldBe 0.98
                tokens[1].confidence.shouldBeNull()
            }

            // isFinal 과 <end> 는 다른 질문이다. 같은 것으로 보면 저장 구조가 틀어진다.
            it("발화 끝 표시를 토큰으로 읽는다") {
                val event = codec.decode(
                    """{"tokens":[{"text":"<end>","start_ms":900,"end_ms":900,"is_final":true}]}""",
                )

                val token = (event as SonioxRealtimeTranscriptionEvent.Tokens).tokens.single()
                token.isEndMarker shouldBe true
                token.isFinalizeMarker shouldBe false
                token.isFinal shouldBe true
            }

            it("finalize 표시도 토큰으로 온다") {
                val event = codec.decode("""{"tokens":[{"text":"<fin>","start_ms":0,"end_ms":0,"is_final":true}]}""")

                (event as SonioxRealtimeTranscriptionEvent.Tokens).tokens.single().isFinalizeMarker shouldBe true
            }

            it("종료 응답을 읽는다") {
                codec.decode("""{"finished":true}""") shouldBe SonioxRealtimeTranscriptionEvent.Finished
            }

            it("오류를 코드와 함께 읽는다") {
                val event = codec.decode("""{"error_code":401,"error_message":"invalid api key"}""")

                val error = event as SonioxRealtimeTranscriptionEvent.Error
                error.code shouldBe "401"
                error.message shouldContain "invalid api key"
            }

            // 업체가 필드를 늘릴 때마다 죽으면 안 된다.
            it("모르는 메시지는 무시한다") {
                codec.decode("""{"total_audio_proc_ms":1200}""").shouldBeNull()
            }

            it("JSON 이 아니면 protocol 오류다") {
                runCatching { codec.decode("not json") }
                    .exceptionOrNull()!!::class shouldBe SonioxRealtimeTranscriptionException.Protocol::class
            }

            it("설정 메시지에 세션의 레이트를 싣는다") {
                val config = codec.configure(apiKey = "key", model = "stt-rt-v5", sampleRate = 16_000, channelCount = 1)

                config shouldContain """"audio_format":"pcm_s16le""""
                config shouldContain """"sample_rate":16000"""
                config shouldContain """"num_channels":1"""
                config shouldContain """"enable_endpoint_detection":true"""
                config shouldContain """"enable_speaker_diarization":false"""
            }

            it("종료 명령은 finalize 다") {
                codec.finalize() shouldContain """"type":"finalize""""
            }
        }
    })
