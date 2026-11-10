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

/**
 * 부착 하나의 정본 경로. 조각을 모아 5초(또는 1MB)마다 S3 에 올리고 올라간 만큼 ACK 한다.
 *
 * 자기 스레드에서 돈다 — 조각을 받는 스레드는 줄에 넣기만 하고 돌아간다. 전사 갈래와 DB 를 기다리지 않는다.
 *
 * ACK 는 [durableThroughSeq] 뒤로 빈칸 없이 이어진 것만 한다. 번호가 거꾸로 와서 뒤 오브젝트가 먼저
 * 올라가도 빈칸이 메워질 때까지 ACK 를 넘기지 않는다 — 넘기면 브라우저가 아직 안 보낸 밀린 조각을 지운다.
 * 못 올라간 것은 1초 뒤 다시 올린다.
 *
 * 밀린 조각(`late`)은 실시간 조각과 다른 버퍼에 모은다. 둘이 번갈아 오므로 한 버퍼면 조각마다 캡처가 뛰어
 * 오브젝트가 조각 하나씩으로 쪼개진다.
 *
 * 줄이 [pendingLimitBytes] 를 넘으면 들어온 오브젝트를 버리고 [onOverflow] 를 한 번 부른다. ACK 는 버린 구간을
 * 건너지 않으므로 브라우저가 들고 있다가 다시 붙어 다시 보낸다.
 */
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
        // 가상 스레드는 MDC 를 물려받지 않는다. 적재 실패 줄이 노트 타임라인에 들게 안에서 싣는다
        withLogContext(LogContext.NOTE_ID to noteId, LogContext.USER_ID to userId, block = ::run)
    }

    fun start() = thread.start()

    /** 막지 않는다. */
    fun offer(chunkSeq: Int, captureSamples: Long, audio: ByteArray, late: Boolean) {
        if (!finishing && !abandoned) inbox.add(Frame(chunkSeq, captureSamples, audio, late))
    }

    /**
     * 남은 것을 전부 올리고 [timeout] 까지 기다린다. 다 올렸으면 true.
     * 못 올린 것은 WARN 이다 — 브라우저가 ACK 뒤를 들고 다시 붙어 이어 간다. 세션이 닫혀 더 못 받는 순간의 ERROR 는
     * 부르는 쪽(TranscriptionStreamHandler.fold)이 낸다.
     */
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

    /** 올리지 않고 멈춘다. 밀려난 부착이다 — 브라우저가 새 부착에 다시 보낸다. */
    fun abandon() {
        abandoned = true
        thread.interrupt()
    }

    private fun run() {
        try {
            while (!abandoned) {
                // 한 번만 읽는다. 올리는 사이에 finish() 가 오면 비우지 않은 버퍼를 두고 끝나 꼬리를 잃는다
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
            // abandon() 이 깨웠다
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
            // 넘친 뒤 줄에 남은 것도 같은 사건이라 줄 없이 버린다. 아직 유실이 아니라 WARN 이다 — ACK 가 버린 구간을
            // 안 건너므로 브라우저가 들고 있다가 다시 보낸다. 끝내 못 받은 유실은 세션이 닫힐 때 부르는 쪽이 ERROR 로 낸다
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
