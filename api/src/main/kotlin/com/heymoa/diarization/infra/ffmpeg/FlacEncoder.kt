package com.heymoa.diarization.infra.ffmpeg

import com.heymoa.diarization.application.MergedAudioEncoder
import com.heymoa.shared.infra.DiarizationProperties
import com.heymoa.transcription.domain.CaptureContract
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

// S3 PUT 은 길이를 먼저 알아야 하는데 FLAC 크기는 인코딩이 끝나야 알아 임시 파일로 뽑습니다.
@Component
class FlacEncoder(private val tmpDir: Path, private val timeout: Duration) : MergedAudioEncoder {
    private val log = LoggerFactory.getLogger(javaClass)

    @Autowired
    constructor(
        properties: DiarizationProperties,
    ) : this(Path.of(properties.tmpDir), DiarizationProperties.ENCODE_TIMEOUT)

    override fun <T> encode(feed: (OutputStream) -> Unit, use: (Path) -> T): T {
        tmpDir.createDirectories()
        val output = kotlin.io.path.createTempFile(tmpDir, "merged-", ".flac")
        try {
            val process = ProcessBuilder(
                "ffmpeg", "-hide_banner", "-nostdin",
                "-f", "s16le", "-ar", CaptureContract.SAMPLE_RATE.toString(), "-ac", "1",
                "-i", "-",
                "-c:a", "flac",
                "-y", output.toString(),
            ).start()

            // stderr 를 읽지 않으면 파이프가 차서 ffmpeg 이 멈춥니다.
            val drain = Thread {
                process.errorStream.transferTo(OutputStream.nullOutputStream())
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
                // 자식 프로세스를 남기면 태스크가 내려가도 ffmpeg 이 디스크를 씁니다.
                process.destroyForcibly()
                throw interrupted
            }
            if (!finished) {
                process.destroyForcibly()
                throw FlacEncodingException("FLAC 인코딩이 ${timeout.toSeconds()}초 안에 안 끝났습니다.")
            }
            drain.join(DRAIN_JOIN_MILLIS)
            if (process.exitValue() != 0) {
                throw FlacEncodingException("FLAC 인코딩 실패: exitCode=${process.exitValue()}")
            }

            log.info("FLAC 인코딩 완료: bytes={}", output.fileSize())
            return use(output)
        } finally {
            output.deleteIfExists()
        }
    }

    companion object {
        private const val DRAIN_JOIN_MILLIS = 2_000L
    }
}
