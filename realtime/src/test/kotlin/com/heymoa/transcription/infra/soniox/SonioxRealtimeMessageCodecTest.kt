package com.heymoa.transcription.infra.soniox

import ch.qos.logback.classic.Level
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.support.log.LogCapture
import com.heymoa.transcription.application.dto.TranscriptionContext
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.net.URI
import java.time.Duration

class SonioxRealtimeMessageCodecTest :
    DescribeSpec({
        val codec = SonioxRealtimeMessageCodec(jacksonObjectMapper())
        val endpointDetection = TranscriptionProperties.EndpointDetectionProperties(
            latencyAdjustmentLevel = 1,
            sensitivity = 0.3,
            maxDelay = Duration.ofMillis(1_500),
        )
        val soniox = TranscriptionProperties.SonioxProperties(
            apiKey = "key",
            endpoint = URI("wss://example.test"),
            model = "stt-rt-v5",
            connectTimeout = Duration.ofSeconds(5),
            finalDrainTimeout = Duration.ofSeconds(10),
            endpointDetection = endpointDetection,
            keepalive = TranscriptionProperties.KeepaliveProperties(
                Duration.ofSeconds(8),
                Duration.ofSeconds(60),
            ),
        )

        fun SonioxRealtimeMessageCodec.single(payload: String) = decode(payload).single()

        describe("회의 맥락을 싣는 시작 메시지는") {
            it("general·text·terms 를 싣고 같은 용어는 하나만 싣는다") {
                val message = codec.configure(
                    soniox,
                    16_000,
                    1,
                    TranscriptionContext(general = listOf("project" to "주간"), terms = listOf("핀볼", "핀볼 "), text = "배경"),
                )

                message shouldContain
                    """"context":{"general":[{"key":"project","value":"주간"}],"text":"배경","terms":["핀볼"]}"""
            }

            it("전역 힌트까지 합친 전체 길이가 상한을 넘으면 안건·용어·배경 순으로 줄이고 값은 로그에 안 남긴다") {
                val capped = soniox.copy(
                    context = TranscriptionProperties.ContextProperties(
                        text = "전역배경",
                        terms = listOf("전역용어"),
                        maxChars = 22,
                    ),
                )
                LogCapture(SonioxRealtimeMessageCodec::class).use { logs ->
                    val message = codec.configure(
                        capped,
                        16_000,
                        1,
                        TranscriptionContext(
                            general = listOf("project" to "주간", "agenda" to "안건".repeat(10)),
                            terms = listOf("핀볼", "결제"),
                            text = "배경",
                        ),
                    )

                    message shouldNotContain "안건"
                    message shouldContain """"terms":["핀볼","결제"]"""
                    message shouldNotContain "전역용어"
                    message shouldContain """"text":"전역배경\n배경""""
                    logs.lines("전사 맥락 상한 적용", Level.WARN).single() shouldBe
                        "전사 맥락 상한 적용: beforeChars=50, afterChars=20, droppedTermCount=1"
                }
            }

            it("맥락이 비면 context 를 키째 싣지 않는다") {
                codec.configure(soniox, 16_000, 1) shouldNotContain "context"
            }
        }

        describe("Soniox 메시지 해석은") {
            // 마지막 확정 토큰이 종료 메시지에 실려 오면 둘 다 나와야 한다. 하나만 내면
            // 그 발화가 사라지거나(토큰만) 종료가 안 온다(finished 만)
            it("한 메시지에 토큰과 종료가 같이 오면 순서대로 둘 다 낸다") {
                val events = codec.decode(
                    """{"tokens":[{"text":"끝","start_ms":0,"end_ms":100,"is_final":true}],"finished":true}""",
                )

                events.size shouldBe 2
                (events[0] as SonioxRealtimeTranscriptionEvent.Tokens).tokens.single().text shouldBe "끝"
                events[1] shouldBe SonioxRealtimeTranscriptionEvent.Finished
            }

            it("확정 토큰과 비확정 토큰을 갈라 읽는다") {
                val event = codec.single(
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

            // 발화 행 tokens 는 업체가 준 토큰을 남기는 자리다. 모델에 없는 필드(화자 등)도 버리지 않는다.
            it("모델에 없는 토큰 필드는 extra 로 보존한다") {
                val event = codec.single(
                    """{"tokens":[{"text":"안녕","start_ms":0,"end_ms":400,"is_final":true,"speaker":"2","translation_status":"none"}]}""",
                )

                val token = (event as SonioxRealtimeTranscriptionEvent.Tokens).tokens.single()
                token.extra shouldBe mapOf("speaker" to "2", "translation_status" to "none")
                token.text shouldBe "안녕"
            }

            // extra 는 tokens 열에 모델 필드와 같은 층으로 쓰여, 같은 이름이면 시각·확정 여부를 덮는다. 크기도 묶어 둔다.
            it("extra 는 우리 필드 이름과 겹치거나 스칼라가 아니거나 긴 값을 싣지 않는다") {
                val long = "x".repeat(201)
                val event = codec.single(
                    """{"tokens":[{"text":"안녕","start_ms":0,"end_ms":400,"is_final":true,"startMs":9,"isFinal":false,"speaker":"2","nested":{"a":1},"list":[1],"long":"$long","score":0.5,"flag":true}]}""",
                )

                val token = (event as SonioxRealtimeTranscriptionEvent.Tokens).tokens.single()
                token.extra shouldBe mapOf("speaker" to "2", "score" to 0.5, "flag" to true)
                token.startMs shouldBe 0
            }

            // isFinal 과 <end> 는 다른 질문이다. 같은 것으로 보면 저장 구조가 틀어진다.
            it("발화 끝 표시를 토큰으로 읽는다") {
                val event = codec.single(
                    """{"tokens":[{"text":"<end>","start_ms":900,"end_ms":900,"is_final":true}]}""",
                )

                val token = (event as SonioxRealtimeTranscriptionEvent.Tokens).tokens.single()
                token.isEndMarker shouldBe true
                token.isFinalizeMarker shouldBe false
                token.isFinal shouldBe true
            }

            it("finalize 표시도 토큰으로 온다") {
                val event = codec.single("""{"tokens":[{"text":"<fin>","start_ms":0,"end_ms":0,"is_final":true}]}""")

                (event as SonioxRealtimeTranscriptionEvent.Tokens).tokens.single().isFinalizeMarker shouldBe true
            }

            it("종료 응답을 읽는다") {
                // **`tokens` 가 같이 온다.** tokens 를 먼저 보고 끊으면 finished 에 도달하지
                // 못하고, 종료를 기다리는 stop 이 매번 시간 초과로 죽는다 — 실제로 그랬다
                codec.single(
                    """{"tokens":[],"final_audio_proc_ms":1560,"total_audio_proc_ms":1680,"finished":true}""",
                ) shouldBe SonioxRealtimeTranscriptionEvent.Finished
            }

            it("오류를 코드와 함께 읽는다") {
                val event = codec.single("""{"error_code":401,"error_message":"invalid api key"}""")

                val error = event as SonioxRealtimeTranscriptionEvent.Error
                error.code shouldBe "401"
                error.message shouldContain "invalid api key"
            }

            // 업체가 필드를 늘릴 때마다 죽으면 안 된다.
            it("모르는 메시지는 무시한다") {
                codec.decode("""{"total_audio_proc_ms":1200}""").shouldBeEmpty()
            }

            it("JSON 이 아니면 protocol 오류다") {
                runCatching { codec.decode("not json") }
                    .exceptionOrNull()!!::class shouldBe SonioxRealtimeTranscriptionException.Protocol::class
            }

            it("설정 메시지에 세션의 레이트를 싣는다") {
                val config = codec.configure(soniox, sampleRate = 16_000, channelCount = 1)

                config shouldContain """"audio_format":"pcm_s16le""""
                config shouldContain """"sample_rate":16000"""
                config shouldContain """"num_channels":1"""
                config shouldContain """"enable_endpoint_detection":true"""
                config shouldContain """"enable_speaker_diarization":true"""
            }

            // 이름이 하나만 틀려도 업체가 세션을 거절한다. 값이 아니라 **이름**을 지키는 자리다
            it("설정 메시지에 발화를 끊는 세 값을 싣는다") {
                val config = codec.configure(soniox, sampleRate = 16_000, channelCount = 1)

                config shouldContain """"endpoint_latency_adjustment_level":1"""
                config shouldContain """"endpoint_sensitivity":0.3"""
                // 계약은 ms 다. Duration 을 그대로 실으면 문자열이 나간다
                config shouldContain """"max_endpoint_delay_ms":1500"""
            }
        }
    })
