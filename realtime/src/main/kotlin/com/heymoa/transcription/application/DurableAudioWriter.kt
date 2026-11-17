package com.heymoa.transcription.application

import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.withLogContext
import com.heymoa.transcription.domain.ChunkSeqCoverage
import com.heymoa.transcription.domain.SessionAudioBuffer
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class DurableAudioWriter(
    private val noteId: String,
    private val userId: String,
    private val sessionId: String,
    private val epoch: Int,
    durableThroughSeq: Int,
    private val ingest: AudioIngestHandler,
    private val clock: Clock,
    private val pendingLimitBytes: Long,
    private val waits: TranscriptionWaits,
    private val onAck: (Int) -> Unit,
    private val onOverflow: () -> Unit,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private class Frame(val chunkSeq: Int, val captureSamples: Long, val audio: ByteArray, val late: Boolean)

    private val inbox = LinkedBlockingQueue<Frame>()
    private val liveBuffer = ingest.newBuffer()
    private val lateBuffer = ingest.newBuffer()
    private val unacked = ArrayDeque<SessionAudioBuffer.PendingObject>()
    private var unackedBytes = 0L
    private var overflowed = false
    private val uploaded = ChunkSeqCoverage(durableThroughSeq)
    private val done = CountDownLatch(1)

    @Volatile
    private var finishing = false

    @Volatile
    private var abandoned = false

    @Volatile
    var ackedThroughSeq = durableThroughSeq
        private set

    private var retryAtNanos = 0L
    private val thread = Thread.ofVirtual().name("transcription-durable-$sessionId").unstarted {
        // 가상 스레드는 MDC 를 물려받지 않아 안에서 싣습니다
        withLogContext(LogContext.NOTE_ID to noteId, LogContext.USER_ID to userId, block = ::run)
    }

    fun start() = thread.start()

    fun offer(chunkSeq: Int, captureSamples: Long, audio: ByteArray, late: Boolean) {
        if (!finishing && !abandoned) inbox.add(Frame(chunkSeq, captureSamples, audio, late))
    }

    fun finish(timeout: Duration): Boolean {
        finishing = true
        if (!done.await(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            abandoned = true
            log.warn(
                "종료 전 오디오 업로드 실패: sessionId={}, epoch={}, ackedThroughSeq={}",
                sessionId,
                epoch,
                ackedThroughSeq,
            )
            return false
        }
        return true
    }

    fun abandon() {
        abandoned = true
        thread.interrupt()
    }

    private fun run() {
        try {
            while (!abandoned) {
                val draining = finishing
                inbox.poll(waits.poll.toMillis(), TimeUnit.MILLISECONDS)?.let(::append)
                while (true) append(inbox.poll() ?: break)
                val now = clock.instant()
                liveBuffer.takeIfDue(now)?.let(::enqueue)
                lateBuffer.takeIfDue(now)?.let(::enqueue)
                if (draining) {
                    liveBuffer.drain()?.let(::enqueue)
                    lateBuffer.drain()?.let(::enqueue)
                }
                upload()
                if (draining && inbox.isEmpty() && unacked.isEmpty()) return
            }
        } catch (_: InterruptedException) {
        } catch (exception: Exception) {
            log.error("오디오 적재 스레드가 예기치 않게 멈췄습니다: sessionId={}", sessionId, exception)
        } finally {
            done.countDown()
        }
    }

    private fun append(frame: Frame) {
        val buffer = if (frame.late) lateBuffer else liveBuffer
        buffer.append(frame.chunkSeq, frame.captureSamples, frame.audio, clock.instant()).ready?.let(::enqueue)
    }

    private fun enqueue(pending: SessionAudioBuffer.PendingObject) {
        if (unackedBytes + pending.audio.size > pendingLimitBytes && unacked.isNotEmpty()) {
            if (overflowed) return
            overflowed = true
            log.warn(
                "S3 미적재 오디오 상한 초과로 오브젝트 무시: sessionId={}, epoch={}, " +
                    "fromSeq={}, toSeq={}, ackedThroughSeq={}",
                sessionId,
                epoch,
                pending.firstChunkSeq,
                pending.lastChunkSeq,
                ackedThroughSeq,
            )
            onOverflow()
            return
        }
        unacked.addLast(pending)
        unackedBytes += pending.audio.size
    }

    private fun upload() {
        if (System.nanoTime() < retryAtNanos) return
        while (true) {
            val head = unacked.firstOrNull() ?: return
            if (!ingest.put(noteId, sessionId, epoch, head)) {
                retryAtNanos = System.nanoTime() + waits.uploadRetry.toNanos()
                return
            }
            unacked.removeFirst()
            unackedBytes -= head.audio.size
            if (uploaded.add(head.firstChunkSeq, head.lastChunkSeq)) {
                ackedThroughSeq = uploaded.throughSeq
                onAck(ackedThroughSeq)
            }
        }
    }
}
