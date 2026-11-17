package com.heymoa.diarization.infra.ffmpeg

import com.heymoa.transcription.domain.CaptureContract
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIf
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.io.path.fileSize

@EnabledIf("ffmpegAvailable")
class FlacEncoderIT {
    @TempDir
    lateinit var tmp: Path

    private fun encoder() = FlacEncoder(tmp, Duration.ofSeconds(30))

    private fun pcm(seconds: Int): ByteArray {
        val samples = CaptureContract.SAMPLE_RATE * seconds
        return ByteArray(samples * 2).also { bytes ->
            for (i in 0 until samples) {
                val v = ((i % 400) * 80 - 16_000)
                bytes[i * 2] = (v and 0xFF).toByte()
                bytes[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
            }
        }
    }

    @Test
    fun `FLAC 을 디코드하면 샘플 수가 합본 PCM 과 같다`() {
        val source = pcm(seconds = 2)

        val decoded = encoder().encode({ it.write(source) }) { flac ->
            ProcessBuilder("ffmpeg", "-hide_banner", "-nostdin", "-i", flac.toString(), "-f", "s16le", "-")
                .start()
                .let { it.inputStream.readBytes().also { _ -> it.waitFor() } }
        }

        assertThat(decoded.size).isEqualTo(source.size)
        assertThat(decoded).isEqualTo(source)
    }

    @Test
    fun `압축이 실제로 줄인다`() {
        val source = pcm(seconds = 5)

        val size = encoder().encode({ it.write(source) }) { it.fileSize() }

        assertThat(size).isLessThan(source.size.toLong())
    }

    @Test
    fun `임시 파일을 남기지 않는다`() {
        encoder().encode({ it.write(pcm(seconds = 1)) }) { it.fileSize() }

        assertThat(tmp.toFile().listFiles()).isEmpty()
    }

    companion object {
        @JvmStatic
        fun ffmpegAvailable(): Boolean = runCatching {
            ProcessBuilder("ffmpeg", "-version").start().waitFor(5, TimeUnit.SECONDS)
        }.getOrDefault(false)
    }
}
