package com.heymoa.transcription.infra.soniox

import com.heymoa.config.documents
import com.heymoa.shared.infra.TranscriptionProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import tools.jackson.module.kotlin.jacksonObjectMapper

/**
 * 공통 문서의 `transcription.*` 를 실제로 바인딩해 만든 시작 메시지가 운영 메시지와
 * **바이트 단위로 같아야 한다.** 설정 키를 늘려도 운영이 보내는 것은 그대로여야 한다 (APP-693).
 * 기본값을 바꾼 것은 APP-720(화자 분리 켬, 끝점 상한 1000ms)과 APP-1012(화자 분리 끔, 끝점 상한 1500ms),
 * APP-1018(끝점 상한 1000ms)이다.
 */
class SonioxConfigMessageSnapshotTest :
    DescribeSpec({
        @EnableConfigurationProperties(TranscriptionProperties::class)
        class Config

        val common = documents().single { it["spring.config.activate.on-profile"] == null }
            .filterKeys { it.startsWith("transcription.") }
            .map { (key, value) -> "$key=$value" }
            .toTypedArray()

        fun runner(vararg env: String) = ApplicationContextRunner()
            .withUserConfiguration(Config::class.java)
            .withPropertyValues(*common, "SONIOX_API_KEY=key", *env)

        fun sonioxOf(vararg env: String): TranscriptionProperties.SonioxProperties {
            var soniox: TranscriptionProperties.SonioxProperties? = null
            runner(*env).run { soniox = it.getBean(TranscriptionProperties::class.java).soniox }
            return requireNotNull(soniox)
        }

        fun startupFailureOf(vararg env: String): Throwable? {
            var failure: Throwable? = null
            runner(*env).run { failure = it.startupFailure }
            return failure
        }

        val codec = SonioxRealtimeMessageCodec(jacksonObjectMapper())

        describe("기본값으로 만든 시작 메시지는") {
            it("운영 메시지와 같다") {
                codec.configure(sonioxOf(), 16_000, 1) shouldBe
                    """{"api_key":"key","model":"stt-rt-v5","audio_format":"pcm_s16le","sample_rate":16000,""" +
                    """"num_channels":1,"enable_endpoint_detection":true,"endpoint_latency_adjustment_level":2,""" +
                    """"endpoint_sensitivity":0.3,"max_endpoint_delay_ms":1000,""" +
                    """"enable_language_identification":true,""" +
                    """"enable_speaker_diarization":false,"language_hints":["ko","en"]}"""
            }
        }

        describe("환경변수로") {
            it("지금 안 보내는 필드를 켤 수 있다") {
                val message = codec.configure(
                    sonioxOf(
                        "SONIOX_LANGUAGE_HINTS=ko",
                        "SONIOX_LANGUAGE_HINTS_STRICT=true",
                        "SONIOX_ENABLE_SPEAKER_DIARIZATION=true",
                        "SONIOX_CONTEXT_TEXT=주간 회의",
                        "SONIOX_CONTEXT_TERMS=헤이모아,pyannote",
                    ),
                    16_000,
                    1,
                )

                message shouldContain """"language_hints":["ko"]"""
                message shouldContain """"language_hints_strict":true"""
                message shouldContain """"enable_speaker_diarization":true"""
                message shouldContain """"context":{"text":"주간 회의","terms":["헤이모아","pyannote"]}"""
            }

            // 문서에 없는 설정이고 360~6000 어느 값도 확정을 못 당겼다 (APP-720). 옛 환경변수가 남아도 안 나간다
            it("확정 전 토큰 상한은 설정해도 안 보낸다") {
                codec.configure(sonioxOf("SONIOX_MAX_NON_FINAL_TOKENS_DURATION_MS=2000"), 16_000, 1) shouldNotContain
                    "max_non_final_tokens_duration_ms"
            }

            it("엔드포인트 감지 값을 비우면 키째 안 보낸다") {
                val message = codec.configure(
                    sonioxOf(
                        "SONIOX_ENDPOINT_LATENCY_ADJUSTMENT_LEVEL=",
                        "SONIOX_ENDPOINT_SENSITIVITY=",
                        "SONIOX_MAX_ENDPOINT_DELAY=",
                    ),
                    16_000,
                    1,
                )

                message shouldNotContain "endpoint_latency_adjustment_level"
                message shouldNotContain "endpoint_sensitivity"
                message shouldNotContain "max_endpoint_delay_ms"
                message shouldNotContain "null"
            }

            it("v5 전용 값을 비우면 다른 모델로 내릴 수 있다") {
                sonioxOf(
                    "SONIOX_MODEL=stt-rt-v4",
                    "SONIOX_ENDPOINT_LATENCY_ADJUSTMENT_LEVEL=",
                    "SONIOX_ENDPOINT_SENSITIVITY=",
                ).model shouldBe "stt-rt-v4"
            }
        }

        describe("업체가 거절하는 조합은 기동에서 실패한다") {
            it("v5 전용 값을 다른 모델에 준다") {
                startupFailureOf("SONIOX_MODEL=stt-rt-v4").shouldNotBeNull()
            }

            it("엔드포인트 값이 범위를 벗어난다") {
                startupFailureOf("SONIOX_ENDPOINT_SENSITIVITY=1.5").shouldNotBeNull()
                startupFailureOf("SONIOX_MAX_ENDPOINT_DELAY=4s").shouldNotBeNull()
            }
        }
    })
