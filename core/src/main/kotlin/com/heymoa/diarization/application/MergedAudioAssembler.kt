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

// PCM 은 헤더가 없어 어디서 잘라도 유효합니다. 조각 바이트를 그대로 이어 붙입니다.
class MergedAudioAssembler(private val source: MergedAudioSource, private val prefetch: Int) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun assemble(plan: MergePlan, sink: OutputStream): Long {
        val pieces = plan.parts.flatMap { it.pieces }
        var written = 0L
        // 가상 스레드는 소켓에서 막혀 있어도 인터럽트에 깨어나고, `close` 가 그것을 기다립니다.
        Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            val window = ArrayDeque<Future<ByteArray>>()
            var next = 0
            try {
                for (piece in pieces) {
                    while (next < pieces.size && window.size < prefetch) {
                        val key = pieces[next++].s3Key
                        window.addLast(executor.submit<ByteArray> { source.open(key).use { it.readAllBytes() } })
                    }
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
