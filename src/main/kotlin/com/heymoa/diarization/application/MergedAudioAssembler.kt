package com.heymoa.diarization.application

import com.heymoa.diarization.domain.MergePlan
import org.slf4j.LoggerFactory
import java.io.InputStream
import java.io.OutputStream

/**
 * 조각을 세션 순서대로 이어 붙인다 (APP-419).
 *
 * **PCM 은 어디서 잘라도 유효하다.** 컨테이너도 헤더도 없어서 바이트를 그냥 붙이면 되고,
 * 그래서 초안에 있던 「경계별 샘플 실측」 단계가 통째로 사라졌다.
 *
 * **합본을 메모리에 안 올린다.** 받은 [OutputStream] 으로 흘려보내고, 그쪽이 ffmpeg 의
 * stdin 이든 파일이든 여기는 모른다.
 *
 * 무엇을 어떤 순서로 붙일지는 [MergePlan] 이 이미 안다 — 조각 목록을 따로 받으면 그 둘이
 * 어긋날 수 있고, 어긋난 채로 크기만 맞으면 **경계가 밀린 합본을 정상으로 제출**한다.
 */
class MergedAudioAssembler(private val source: MergedAudioSource) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * @return 실제로 쓴 바이트 수. [MergePlan.expectedBytes] 와 같아야 한다.
     * @throws MergedAudioSizeMismatchException 크기가 어긋나면. **제출하기 전에 멈춘다.**
     */
    fun assemble(plan: MergePlan, sink: OutputStream): Long {
        var written = 0L
        var objects = 0
        for (part in plan.parts) {
            for (piece in part.pieces) {
                val from = piece.offsetSamples * BYTES_PER_SAMPLE
                val until = from + piece.samples * BYTES_PER_SAMPLE
                val objectBytes = source.open(piece.s3Key).use { copyRange(it, sink, from, until) }
                val expected = piece.objectSamples * BYTES_PER_SAMPLE
                // **합계만 보면 안 된다.** 행과 객체가 어긋나도 합계는 우연히 맞을 수 있고,
                // 그때는 세션 경계가 밀려 있다
                if (objectBytes != expected) {
                    throw MergedAudioSizeMismatchException(
                        "조각 크기가 행과 다릅니다: key=${piece.s3Key}, 기대=$expected, 실제=$objectBytes",
                    )
                }
                written += until - from
                objects++
            }
        }
        sink.flush()

        if (written != plan.expectedBytes) {
            throw MergedAudioSizeMismatchException(
                "합본 크기가 기대와 다릅니다: 기대=${plan.expectedBytes}, 실제=$written",
            )
        }
        log.info("합본 조립 완료: sessions={}, objects={}, bytes={}", plan.parts.size, objects, written)
        return written
    }

    /** `[from, until)` 만 [sink] 로 보내고 끝까지 읽는다. @return 읽은 전체 바이트 수. */
    private fun copyRange(input: InputStream, sink: OutputStream, from: Long, until: Long): Long {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var position = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return position
            val start = (from - position).coerceIn(0, read.toLong()).toInt()
            val end = (until - position).coerceIn(0, read.toLong()).toInt()
            if (end > start) sink.write(buffer, start, end - start)
            position += read
        }
    }

    private companion object {
        const val BYTES_PER_SAMPLE = 2L
    }
}
