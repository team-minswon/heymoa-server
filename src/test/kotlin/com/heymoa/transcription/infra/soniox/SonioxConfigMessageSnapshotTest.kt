package com.heymoa.transcription.infra.soniox

import com.heymoa.config.documents
import com.heymoa.transcription.infra.TranscriptionProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import tools.jackson.module.kotlin.jacksonObjectMapper

/**
 * 공통 문서의 `transcription.*` 를 실제로 바인딩해 만든 시작 메시지가 설정화 전 운영 메시지와
 * **바이트 단위로 같아야 한다.** 설정 키를 늘려도 운영이 보내는 것은 그대로여야 한다 (APP-693).
 */
class SonioxConfigMessageSnapshotTest :
    DescribeSpec({
        @EnableConfigurationProperties(TranscriptionProperties::class)
        class Config

        val common = documents().single { it["spring.config.activate.on-profile"] == null }
            .filterKeys { it.startsWith("transcription.") }
            .map { (key, value) -> "$key=$value" }
            .toTypedArray()

        fun sonioxOf(vararg env: String): TranscriptionProperties.SonioxProperties {
            var soniox: TranscriptionProperties.SonioxProperties? = null
            ApplicationContextRunner()
                .withUserConfiguration(Config::class.java)
                .withPropertyValues(*common, *env)
                .run { soniox = it.getBean(TranscriptionProperties::class.java).soniox }
            return requireNotNull(soniox)
        }

        val codec = SonioxRealtimeMessageCodec(jacksonObjectMapper())

        describe("기본값으로 만든 시작 메시지는") {
            it("설정화 전 운영 메시지와 같다") {
                val soniox = sonioxOf("SONIOX_API_KEY=key")

                codec.configure(soniox.apiKey, soniox.model, 16_000, 1, soniox.endpointDetection) shouldBe
                    """{"api_key":"key","model":"stt-rt-v5","audio_format":"pcm_s16le","sample_rate":16000,""" +
                    """"num_channels":1,"enable_endpoint_detection":true,"endpoint_latency_adjustment_level":2,""" +
                    """"endpoint_sensitivity":0.3,"max_endpoint_delay_ms":1500,"enable_language_identification":true,""" +
                    """"enable_speaker_diarization":false,"language_hints":["ko","en"]}"""
            }
        }
    })
