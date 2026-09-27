package com.heymoa.transcription.presentation.scheduler

import com.heymoa.transcription.application.AudioObjectStore
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * 새 태스크의 첫 S3 호출은 SDK·자격 증명·TLS 비용으로 300~500ms 다 (APP-726). 그 첫 호출이 재부착의 대조에 걸리면
 * 옮겨 온 회의가 그만큼 늦게 붙는다. 기동 때 한 번 불러 그 비용을 미리 치른다.
 *
 * `ApplicationRunner` 는 readiness 가 ACCEPTING_TRAFFIC 으로 바뀌기 전에 돈다 — ALB 가 붙이기 전에 끝난다.
 * 실패·지연은 기동을 막지 않는다. 막으면 S3 가 흔들릴 때 새 태스크가 안 떠서 배포가 멈춘다.
 */
@Component
class AudioStoreWarmup(private val store: AudioObjectStore, private val limit: Duration = Duration.ofSeconds(3)) :
    ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun run(args: ApplicationArguments) {
        if (!store.enabled) return
        val startedAt = System.nanoTime()
        var failure: Throwable? = null
        // 부착 전 대조와 같은 호출(ListObjectsV2)·같은 접두어 아래라 같은 권한·같은 연결을 데운다. 없는 접두어라 빈 쪽 하나로 끝난다
        val call = Thread.ofVirtual().name("audio-store-warmup").start {
            runCatching { store.list(WARMUP_PREFIX) }.onFailure { failure = it }
        }
        val finished = call.join(limit)
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
        val error = failure
        when {
            !finished -> log.warn("오디오 S3 데우기가 상한을 넘어 기다리지 않고 기동합니다: elapsedMs={}", elapsedMs)

            error != null -> log.warn(
                "오디오 S3 데우기 실패, 그대로 기동합니다: errorType={}, elapsedMs={}",
                error.javaClass.simpleName,
                elapsedMs,
                error,
            )

            else -> log.info("오디오 S3 연결을 데웠습니다: elapsedMs={}", elapsedMs)
        }
    }

    companion object {
        private const val WARMUP_PREFIX = "notes/warmup/"
    }
}
