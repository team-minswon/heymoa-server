package com.heymoa.transcription.presentation.scheduler

import com.heymoa.shared.application.AudioObjectStore
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.concurrent.TimeUnit

/** 새 태스크의 첫 S3 호출은 300~500ms 라 기동 때 미리 치릅니다. `ApplicationRunner` 는 readiness 가 ACCEPTING_TRAFFIC 이 되기 전에 돕니다. */
@Component
class AudioStoreWarmup(private val store: AudioObjectStore, private val limit: Duration = Duration.ofSeconds(3)) :
    ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun run(args: ApplicationArguments) {
        if (!store.enabled) return
        val startedAt = System.nanoTime()
        var failure: Throwable? = null
        val call = Thread.ofVirtual().name("audio-store-warmup").start {
            runCatching { store.list(WARMUP_PREFIX) }.onFailure { failure = it }
        }
        val finished = call.join(limit)
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
        val error = failure
        when {
            !finished -> log.warn("오디오 S3 데우기 실패: reason=timeout, elapsedMs={}", elapsedMs)

            error != null -> log.warn(
                "오디오 S3 데우기 실패: exception={}, elapsedMs={}",
                error.javaClass.simpleName,
                elapsedMs,
            )

            else -> log.info("오디오 S3 데우기 완료: elapsedMs={}", elapsedMs)
        }
    }

    companion object {
        private const val WARMUP_PREFIX = "notes/warmup/"
    }
}
