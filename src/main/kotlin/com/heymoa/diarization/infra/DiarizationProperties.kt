package com.heymoa.diarization.infra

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
    val watchdog: WatchdogProperties,
) {
    data class PyannoteProperties(
        /** **비면 조립을 시작하지 않는다.** 조립까지 하고 제출에서 실패하면 디스크만 쓰고 아무것도 안 남는다. */
        val apiKey: String,
        /** webhook 서명 검증에만 쓴다. 이것도 비면 결과를 못 받는다. */
        val webhookSecret: String,
        val baseUrl: URI,
        /** 우리 webhook 주소. 인프라 등록이 아니라 **제출 요청 본문의 필드**다. */
        val webhookUrl: String,
        val model: String,
        /** 오래된 요청을 재생 공격으로 거르는 창. */
        val signatureTolerance: Duration,
    ) {
        val enabled: Boolean get() = apiKey.isNotBlank() && webhookSecret.isNotBlank()
    }

    data class WatchdogProperties(
        val enabled: Boolean,
        val interval: Duration,
        /** 제출하고 이만큼 지나도록 webhook 이 안 오면 조회로 주워 온다. */
        val pollAfter: Duration,
        /** **업체의 결과 보존 한도.** 넘기면 복구가 불가능하므로 실패로 마감한다. */
        val resultTtl: Duration,
    )
}
