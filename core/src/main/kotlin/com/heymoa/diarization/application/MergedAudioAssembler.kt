package com.heymoa.diarization.application

import com.heymoa.diarization.domain.MergePlan
import com.heymoa.transcription.domain.CaptureContract
import org.slf4j.LoggerFactory
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future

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
 *
 * **조각을 [prefetch] 개까지 미리 받는다 (APP-733).** 시간은 바이트가 아니라 GET 수에 비례해서
 * (조각 하나 약 64ms), 5초 조각 791개를 하나씩 받으면 50초가 걸렸다. 받은 조각은 메모리에
 * 올리지만 조각 하나라 창 전체도 수 MB 다. 붙이는 순서는 plan 순서 그대로다.
 */
class MergedAudioAssembler(private val source: MergedAudioSource, private val prefetch: Int) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * @return 실제로 쓴 바이트 수. [MergePlan.expectedBytes] 와 같아야 한다.
     * @throws MergedAudioSizeMismatchException 크기가 어긋나면. **제출하기 전에 멈춘다.**
     */
    fun assemble(plan: MergePlan, sink: OutputStream): Long {
        val pieces = plan.parts.flatMap { it.pieces }
        var written = 0L
        // 가상 스레드는 소켓에서 막혀 있어도 인터럽트에 깨어난다. close 가 그것을 기다린다
        Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            val window = ArrayDeque<Future<ByteArray>>()
            var next = 0
            try {
                for (piece in pieces) {
                    while (next < pieces.size && window.size < prefetch) {
                        val key = pieces[next++].s3Key
                        window.addLast(executor.submit<ByteArray> { source.open(key).use { it.readAllBytes() } })
                    }
                    // 다 받은 뒤에 뺀다. 먼저 빼면 기다리다 인터럽트될 때 이 GET 이 취소 대상에서 빠진다
                    val bytes = try {
                        window.first().get()
                    } catch (e: ExecutionException) {
                        throw e.cause ?: e
                    }
                    window.removeFirst()
                    val from = piece.offsetSamples * CaptureContract.BYTES_PER_SAMPLE
                    val until = from + piece.samples * CaptureContract.BYTES_PER_SAMPLE
                    val objectBytes = copyRange(ByteArrayInputStream(bytes), sink, from, until)
                    val expected = piece.objectSamples * CaptureContract.BYTES_PER_SAMPLE
                    // **합계만 보면 안 된다.** 행과 객체가 어긋나도 합계는 우연히 맞을 수 있고,
                    // 그때는 세션 경계가 밀려 있다
                    if (objectBytes != expected) {
                        throw MergedAudioSizeMismatchException(
                            "조각 크기가 행과 다릅니다: key=${piece.s3Key}, 기대=$expected, 실제=$objectBytes",
                        )
                    }
                    written += until - from
                }
            } finally {
                window.forEach { it.cancel(true) }
            }
        }
        sink.flush()

        if (written != plan.expectedBytes) {
            throw MergedAudioSizeMismatchException(
                "합본 크기가 기대와 다릅니다: 기대=${plan.expectedBytes}, 실제=$written",
            )
        }
        log.info("합본 조립 완료: sessionCount={}, objectCount={}, bytes={}", plan.parts.size, pieces.size, written)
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
}
