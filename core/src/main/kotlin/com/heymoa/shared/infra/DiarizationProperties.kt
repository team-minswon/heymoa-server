package com.heymoa.shared.infra

import com.fasterxml.jackson.annotation.JsonInclude
import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/**
 * 화자 분리 설정 (APP-419).
 *
 * **미결 셋을 코드에 안 박는다.** `model`·`numSpeakers`·`exclusive` 는 실측 전이라
 * 상수로 두면 바꿀 때마다 배포가 필요해진다.
 */
@ConfigurationProperties(prefix = "diarization")
data class DiarizationProperties(
    val pyannote: PyannoteProperties,
    /**
     * 합본 임시 파일이 사는 곳. **root overlay 를 쓰지 않는다** — 채우면 조립만이 아니라
     * API 도 같이 멈춘다.
     */
    val tmpDir: String,
    /**
     * lease 유효 시간. 넘으면 다른 인스턴스가 집어 간다.
     *
     * **조립 최장 시간보다 넉넉해야 한다** — 짧으면 멀쩡히 돌고 있는 조립을 둘이 하게 된다.
     */
    val leaseDuration: Duration,
    /** 합본 조립이 미리 받아 두는 조각 수 (APP-733). 곧 동시 GET 수다. */
    val assemblePrefetch: Int,
    /**
     * 서버 한 대가 동시에 조립하는 잡 수 (APP-749). 조립은 ffmpeg 인코딩이라 server CPU 를 API 와 나눠 쓴다.
     * 긴 회의(2시간 넘게)는 한 건이 CPU 한 코어를 30초쯤 문다.
     */
    val assembleConcurrency: Int,
    val watchdog: WatchdogProperties,
) {
    init {
        // S3 client 연결 풀 기본 상한이 50 이다. 넘기면 남는 GET 은 연결을 기다리다 타임아웃으로 죽는다
        require(assembleConcurrency in 1..4) { "diarization.assemble-concurrency 는 1..4 이어야 합니다: $assembleConcurrency" }
        // 인코딩이 lease 보다 길면 멀쩡히 인코딩하는 잡을 남이 다시 집어 둘이 조립·제출한다
        require(leaseDuration > ENCODE_TIMEOUT) {
            "diarization.lease-duration 은 인코딩 상한(${ENCODE_TIMEOUT})보다 길어야 합니다: $leaseDuration"
        }
        require(assemblePrefetch in 1..50) { "diarization.assemble-prefetch 는 1..50 이어야 합니다: $assemblePrefetch" }
    }

    companion object {
        /**
         * 인코딩 상한. **한 시간짜리 회의가 몇 분**이라 넉넉히 잡는다 — 여기 걸리는 것은
         * 느린 것이 아니라 ffmpeg 이 멈춘 것이다.
         */
        val ENCODE_TIMEOUT: Duration = Duration.ofMinutes(10)
    }

    data class PyannoteProperties(
        /** **비면 조립을 시작하지 않는다.** 조립까지 하고 제출에서 실패하면 디스크만 쓰고 아무것도 안 남는다. */
        val apiKey: String,
        /** webhook 서명 검증에만 쓴다. 이것도 비면 결과를 못 받는다. */
        val webhookSecret: String,
        val baseUrl: URI,
        /** 우리 webhook 주소. 인프라 등록이 아니라 **제출 요청 본문의 필드**다. */
        val webhookUrl: String,
        val options: DiarizeOptions,
        /** 오래된 요청을 재생 공격으로 거르는 창. */
        val signatureTolerance: Duration,
    ) {
        val enabled: Boolean get() = apiKey.isNotBlank() && webhookSecret.isNotBlank()
    }

    /**
     * `POST /diarize` 본문의 옵션. null 은 요청에 싣지 않아 업체 기본값을 따른다.
     *
     * **업체가 400 으로 거절할 조합은 여기서 던져 기동을 막는다.** 제출은 회의가 끝난 뒤에야
     * 일어나서, 런타임에 터지면 그 사이 끝난 회의가 전부 화자 없이 남는다.
     * 계약: https://docs.pyannote.ai/api-reference/diarize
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

        /**
         * 회의 참여자 수를 화자 상한으로 싣는다 (APP-720). 환경변수로 화자 수를 하나라도 줬으면 그쪽이
         * 이긴다 — 업체가 `numSpeakers` 와 min/max 를 같이 받으면 거절한다. 참여자가 없거나 수를 모르면
         * 안 싣는다.
         *
         * **한 명이어도 싣는다** (APP-1104). 예전에는 상한 1 이면 녹음기 하나를 여럿이 쓰는 회의가 한
         * 화자로 뭉친다고 한 명 이하를 안 실었다. 이제 회의 종료 확인창이 참여자를 직접 보여 주고
         * 지정을 안내하므로, 종료 때 한 명이면 말한 사람이 한 명이라는 사용자의 답으로 받는다.
         * 정확히 N 명(`numSpeakers`)이 아니라 상한을 주는 것은, 참여자에 말하지 않은 사람이 있어도 한
         * 화자를 억지로 쪼개지 않으려는 것이다.
         */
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

    data class WatchdogProperties(
        val interval: Duration,
        /** 제출하고 이만큼 지나도록 webhook 이 안 오면 조회로 주워 온다. */
        val pollAfter: Duration,
        /**
         * **업체의 결과 보존 한도.** 넘기면 복구가 불가능하므로 실패로 마감한다. 업체에 내지 못한 잡(조립 대기·조립 중)도 생성부터
         * 이만큼이 지나면 실패로 마감한다 — 회의 확정이 화자 분리를 이 하루보다 오래 기다리지 않는다.
         */
        val resultTtl: Duration,
    )
}
