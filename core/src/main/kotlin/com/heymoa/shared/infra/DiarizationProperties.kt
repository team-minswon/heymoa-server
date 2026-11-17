package com.heymoa.shared.infra

import com.fasterxml.jackson.annotation.JsonInclude
import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

@ConfigurationProperties(prefix = "diarization")
data class DiarizationProperties(
    val pyannote: PyannoteProperties,
    val tmpDir: String,
    val leaseDuration: Duration,
    val assemblePrefetch: Int,
    val assembleConcurrency: Int,
    val watchdog: WatchdogProperties,
) {
    init {
        // S3 client 연결 풀 기본 상한이 50 이라 넘기면 남는 GET 이 연결을 기다리다 타임아웃으로 죽습니다
        require(assembleConcurrency in 1..4) { "diarization.assemble-concurrency 는 1..4 이어야 합니다: $assembleConcurrency" }
        require(leaseDuration > ENCODE_TIMEOUT) {
            "diarization.lease-duration 은 인코딩 상한(${ENCODE_TIMEOUT})보다 길어야 합니다: $leaseDuration"
        }
        require(assemblePrefetch in 1..50) { "diarization.assemble-prefetch 는 1..50 이어야 합니다: $assemblePrefetch" }
    }

    companion object {
        val ENCODE_TIMEOUT: Duration = Duration.ofMinutes(10)
    }

    data class PyannoteProperties(
        val apiKey: String,
        val webhookSecret: String,
        val baseUrl: URI,
        val webhookUrl: String,
        val options: DiarizeOptions,
        val signatureTolerance: Duration,
    ) {
        val enabled: Boolean get() = apiKey.isNotBlank() && webhookSecret.isNotBlank()
    }

    /**
     * `POST /diarize` 옵션입니다. null 은 싣지 않아 업체 기본값을 따릅니다. 업체가 400 으로 거절할 조합은 기동에서
     * 막습니다(https://docs.pyannote.ai/api-reference/diarize).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    data class DiarizeOptions(
        val model: String,
        val numSpeakers: Int? = null,
        val minSpeakers: Int? = null,
        val maxSpeakers: Int? = null,
        val exclusive: Boolean? = null,
        val turnLevelConfidence: Boolean? = null,
        val confidence: Boolean? = null,
        val vadSensitivity: Double? = null,
        val crosstalkSensitivity: Double? = null,
        val speechProbability: Boolean? = null,
        val crosstalkProbability: Boolean? = null,
        val speakerProbability: Boolean? = null,
    ) {
        init {
            require(model in MODELS) { "diarization.pyannote.options.model 은 $MODELS 중 하나여야 합니다: $model" }
            listOfNotNull(numSpeakers, minSpeakers, maxSpeakers).forEach {
                require(it >= 1) { "화자 수는 1 이상이어야 합니다: $it" }
            }
            require(numSpeakers == null || (minSpeakers == null && maxSpeakers == null)) {
                "numSpeakers 는 minSpeakers·maxSpeakers 와 같이 줄 수 없습니다."
            }
            require(minSpeakers == null || maxSpeakers == null || minSpeakers <= maxSpeakers) {
                "minSpeakers($minSpeakers) 가 maxSpeakers($maxSpeakers) 보다 큽니다."
            }
            listOfNotNull(vadSensitivity, crosstalkSensitivity).forEach {
                require(it in -5.0..5.0) { "민감도는 -5..5 여야 합니다: $it" }
            }
            val precision3Only = mapOf(
                "vadSensitivity" to vadSensitivity,
                "crosstalkSensitivity" to crosstalkSensitivity,
                "speechProbability" to speechProbability,
                "crosstalkProbability" to crosstalkProbability,
                "speakerProbability" to speakerProbability,
            ).filterValues { it != null }.keys
            require(model == PRECISION_3 || precision3Only.isEmpty()) {
                "$precision3Only 는 $PRECISION_3 에서만 쓸 수 있습니다: model=$model"
            }
            require(model != PRECISION_3 || confidence == null) {
                "confidence 는 $PRECISION_3 이 거절합니다. speechProbability 등을 쓰세요."
            }
        }

        /** 업체가 `numSpeakers` 와 min/max 를 같이 받으면 거절해, 환경변수로 화자 수를 줬으면 그쪽이 이깁니다. */
        fun forMeeting(participantCount: Int?): DiarizeOptions = when {
            numSpeakers != null || minSpeakers != null || maxSpeakers != null -> this
            participantCount == null || participantCount < 1 -> this
            else -> copy(maxSpeakers = participantCount)
        }

        private companion object {
            const val PRECISION_3 = "precision-3"
            val MODELS = setOf("precision-2", "community-1", PRECISION_3)
        }
    }

    /** [resultTtl] 은 업체의 결과 보존 한도입니다. 넘기면 복구가 불가능해 실패로 마감합니다. */
    data class WatchdogProperties(val interval: Duration, val pollAfter: Duration, val resultTtl: Duration)
}
