package com.heymoa.diarization.infra.ffmpeg

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIf
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Duration
import kotlin.io.path.fileSize

/**
 * ffmpeg 을 **실제로 돌린다.** 파이프·exit code·stderr 는 목으로 못 본다.
 *
 * **ffmpeg 이 없으면 건너뛴다.** CI 도 로컬도 없을 수 있는데, 여기서 실패로 만들면 그
 * 실패가 일상이 되어 아무도 안 본다. 대신 운영 이미지에는 반드시 들어가야 하고
 * (Dockerfile), 없으면 **첫 배포에서 조립이 통째로 실패한다.**
 */
@EnabledIf("ffmpegAvailable")
class FlacEncoderIT {
    @TempDir
    lateinit var tmp: Path

    private fun encoder() = FlacEncoder(tmp, Duration.ofSeconds(30))

    /** 1초짜리 16 kHz mono PCM. 톱니파라 0으로만 채운 것보다 압축이 현실적이다. */
    private fun pcm(seconds: Int): ByteArray {
        val samples = FlacEncoder.SAMPLE_RATE * seconds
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
            // 되돌려서 바이트가 그대로인지 본다 — 무손실이 아니면 여기서 갈린다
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
        // 스케줄러에 맡기면 그 사이에 디스크가 차고, 그러면 API 도 같이 멈춘다
        encoder().encode({ it.write(pcm(seconds = 1)) }) { it.fileSize() }

        assertThat(tmp.toFile().listFiles()).isEmpty()
    }

    @Test
    fun `홀수 바이트를 ffmpeg 는 안 막는다 — 막는 것은 우리 쪽이다`() {
        // **실측(2026-08-18): ffmpeg 는 남는 1바이트를 조용히 버리고 exit 0 을 낸다.**
        // 여기서 걸릴 것으로 기대하면 안 된다.
        //
        // PCM16 에서 홀수 바이트는 잘린 샘플이고 그대로 두면 뒤가 반 샘플씩 밀리는데,
        // 그 방어는 두 곳에 이미 있다 — `AudioObject` 가 짝수 바이트를 강제하고,
        // `MergedAudioAssembler` 가 조각마다 행이 말한 크기와 대조한다.
        val size = encoder().encode({ it.write(byteArrayOf(1)) }) { it.fileSize() }

        assertThat(size).isPositive()
    }

    companion object {
        @JvmStatic
        fun ffmpegAvailable(): Boolean = FlacEncoder.available()
    }
}
