package com.heymoa.diarization.infra.ffmpeg

import com.heymoa.diarization.application.MergedAudioEncoder
import com.heymoa.diarization.infra.DiarizationProperties
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component
import java.io.OutputStream
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.fileSize

/**
 * PCM 을 FLAC 무손실로 줄인다 (APP-419).
 *
 * pyannote 가 압축을 권한다 — 1시간이 115 MB 에서 **약 60 MB** 로 준다. 손실 압축을 안
 * 쓰는 이유는 아끼는 46 MB 가 전송으로 **3초**여서다.
 *
 * **임시 파일로 뽑는다.** S3 PUT 은 길이를 미리 알아야 하는데 FLAC 결과 크기는 인코딩이
 * 끝나야 안다. 그 파일을 root overlay 에 두면 **조립 하나가 API 까지 멈추므로** 전용
 * 디렉터리를 받는다.
 */
@Component
class FlacEncoder(private val tmpDir: Path, private val timeout: Duration) : MergedAudioEncoder {
    /** 운영 경로. 임시 디렉터리와 상한은 설정이 정한다. */
    @Autowired
    constructor(properties: DiarizationProperties) : this(Path.of(properties.tmpDir), ENCODE_TIMEOUT)

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * [feed] 가 쓰는 PCM 을 FLAC 으로 인코딩해 임시 파일에 남기고 [use] 에 넘긴다.
     *
     * 파일은 **`finally` 에서 지운다.** 스케줄러에 맡기면 그 사이에 디스크가 찬다.
     */
    override fun <T> encode(feed: (OutputStream) -> Unit, use: (Path) -> T): T {
        tmpDir.createDirectories()
        val output = kotlin.io.path.createTempFile(tmpDir, "merged-", ".flac")
        try {
            val process = ProcessBuilder(
                "ffmpeg", "-hide_banner", "-nostdin",
                "-f", "s16le", "-ar", SAMPLE_RATE.toString(), "-ac", "1",
                "-i", "-",
                "-c:a", "flac",
                "-y", output.toString(),
            ).start()

            // **stderr 를 반드시 읽는다.** 안 읽으면 파이프가 차서 ffmpeg 이 멈추고,
            // 실패했을 때 남는 것이 「exit 1」 하나뿐이라 원인을 못 찾는다.
            val stderr = StringBuilder()
            val drain = Thread {
                process.errorStream.bufferedReader().forEachLine { line ->
                    if (stderr.length < STDERR_LIMIT) stderr.appendLine(line)
                }
            }.apply {
                isDaemon = true
                start()
            }

            runCatching { process.outputStream.use(feed) }
                .onFailure {
                    process.destroyForcibly()
                    throw it
                }

            val finished = try {
                process.waitFor(timeout.toSeconds(), TimeUnit.SECONDS)
            } catch (interrupted: InterruptedException) {
                // 종료 신호로 끊겼다. 자식 프로세스를 남기면 태스크가 내려가도 ffmpeg 이 디스크를 쓴다
                process.destroyForcibly()
                throw interrupted
            }
            if (!finished) {
                process.destroyForcibly()
                throw FlacEncodingException("FLAC 인코딩이 ${timeout.toSeconds()}초 안에 안 끝났습니다.")
            }
            drain.join(DRAIN_JOIN_MILLIS)
            if (process.exitValue() != 0) {
                throw FlacEncodingException("FLAC 인코딩 실패 (exit=${process.exitValue()}): $stderr")
            }

            log.info("FLAC 인코딩 완료: bytes={}", output.fileSize())
            return use(output)
        } finally {
            // 스케줄러가 아니라 여기서 지운다. 맡기면 그 사이에 디스크가 찬다
            output.deleteIfExists()
        }
    }

    companion object {
        /** 캡처 계약값이다. 세션이 다른 값을 열었으면 부르는 쪽이 리샘플을 붙인다. */
        const val SAMPLE_RATE = 16_000
        private const val STDERR_LIMIT = 8_192
        private const val DRAIN_JOIN_MILLIS = 2_000L

        /**
         * 인코딩 상한. **한 시간짜리 회의가 몇 분**이라 넉넉히 잡는다 — 여기 걸리는 것은
         * 느린 것이 아니라 ffmpeg 이 멈춘 것이다.
         */
        val ENCODE_TIMEOUT: Duration = Duration.ofMinutes(10)

        /** ffmpeg 이 있나. 없는 환경의 테스트는 이것으로 건너뛴다. */
        fun available(): Boolean = runCatching {
            ProcessBuilder("ffmpeg", "-version").start().waitFor(5, TimeUnit.SECONDS)
        }.getOrDefault(false)
    }
}
