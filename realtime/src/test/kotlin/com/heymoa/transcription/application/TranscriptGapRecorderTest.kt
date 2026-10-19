package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptGap
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.springframework.transaction.CannotCreateTransactionException

class TranscriptGapRecorderTest :
    DescribeSpec({
        val sessionId = "0HZX2K7M9Q4AB"

        it("회의 삭제 후 대기 공백과 늦은 콜백을 버려 재시도하지 않는다") {
            var attempts = 0
            val repository = mockk<TranscriptGapRepository> {
                every { save(any()) } answers {
                    attempts++
                    throw CannotCreateTransactionException("db down")
                }
            }
            val recorder = TranscriptGapRecorder(sessionId, 3, repository)
            recorder.add(TranscriptGap.Kind.TRIM, 0, 1000)
            recorder.flush()
            recorder.hasUnsaved() shouldBe true
            recorder.discard()
            recorder.add(TranscriptGap.Kind.TRIM, 1000, 2000) shouldBe 0L
            recorder.close()
            recorder.flush()

            recorder.hasUnsaved() shouldBe false
            attempts shouldBe 1
        }

        class Saved(val gap: TranscriptGap, val endedAtMs: Long)

        fun repository(saved: MutableList<Saved>, failures: Int = 0): TranscriptGapRepository {
            var remaining = failures
            return mockk {
                every { save(any()) } answers {
                    if (remaining-- > 0) throw CannotCreateTransactionException("db down")
                    firstArg<TranscriptGap>().also { saved += Saved(it, it.endedAtMs) }
                }
            }
        }

        // 행은 늘어날 때마다 다시 쓰여 기록 줄의 toMs-fromMs 를 더하면 같은 구간을 여러 번 센다. 새로 덮은 만큼만 돌려준다
        it("구간을 더할 때 새로 덮은 길이만 돌려주고 이미 덮은 곳은 다시 세지 않는다") {
            val recorder = TranscriptGapRecorder(sessionId, 3, repository(mutableListOf()))

            recorder.add(TranscriptGap.Kind.NOT_SENT, 0, 1_000) shouldBe 1_000L
            recorder.flush()
            recorder.add(TranscriptGap.Kind.NOT_SENT, 500, 1_500) shouldBe 500L
            recorder.add(TranscriptGap.Kind.NOT_SENT, 200, 800) shouldBe 0L
            recorder.add(TranscriptGap.Kind.NOT_SENT, 3_000, 3_100) shouldBe 100L
            recorder.add(TranscriptGap.Kind.TRIM, 0, 1_000) shouldBe 1_000L
            recorder.add(TranscriptGap.Kind.TRIM, 2_000, 1_000) shouldBe 0L
        }

        it("이어진 구간은 쓴 뒤에도 같은 행을 늘리고, 끊기면 새 행을 연다") {
            val saved = mutableListOf<Saved>()
            val recorder = TranscriptGapRecorder(sessionId, 3, repository(saved))

            recorder.add(TranscriptGap.Kind.TRIM, 0, 1_000)
            recorder.add(TranscriptGap.Kind.TRIM, 1_000, 1_500)
            recorder.flush()
            recorder.add(TranscriptGap.Kind.TRIM, 1_500, 2_000)
            recorder.flush()
            recorder.add(TranscriptGap.Kind.TRIM, 5_000, 6_000)
            recorder.flush()

            saved.map { it.endedAtMs } shouldContainExactly listOf(1_500L, 2_000L, 6_000L)
            (saved[0].gap === saved[1].gap) shouldBe true
            (saved[1].gap === saved[2].gap) shouldBe false
            saved[2].gap.startedAtMs shouldBe 5_000
        }

        it("앞선 구간이 늦게 와도 삼키지 않고 새 행으로 남기며, 뒤에 이어지는 구간은 원래 행을 늘린다") {
            val saved = mutableListOf<Saved>()
            val recorder = TranscriptGapRecorder(sessionId, 3, repository(saved))

            recorder.add(TranscriptGap.Kind.TRIM, 10_000, 11_000)
            recorder.add(TranscriptGap.Kind.TRIM, 8_000, 9_000)
            recorder.add(TranscriptGap.Kind.TRIM, 11_000, 12_000)
            recorder.flush()

            saved.map { it.gap.startedAtMs to it.endedAtMs } shouldContainExactly
                listOf(10_000L to 12_000L, 8_000L to 9_000L)
        }

        it("겹치거나 맞닿는 앞선 구간은 같은 행의 시작을 당긴다") {
            val saved = mutableListOf<Saved>()
            val recorder = TranscriptGapRecorder(sessionId, 3, repository(saved))

            recorder.add(TranscriptGap.Kind.TRIM, 10_000, 11_000)
            recorder.add(TranscriptGap.Kind.TRIM, 9_500, 10_500)
            recorder.add(TranscriptGap.Kind.TRIM, 9_000, 9_500)
            recorder.flush()

            saved.single().let {
                it.gap.startedAtMs shouldBe 9_000
                it.endedAtMs shouldBe 11_000
            }
        }

        it("종류가 다르면 겹쳐도 따로 남는다") {
            val saved = mutableListOf<Saved>()
            val recorder = TranscriptGapRecorder(sessionId, 3, repository(saved))

            recorder.add(TranscriptGap.Kind.TRIM, 0, 1_000)
            recorder.add(TranscriptGap.Kind.UNANSWERED, 500, 1_200)
            recorder.flush()

            saved.map { it.gap.kind } shouldContainExactly
                listOf(TranscriptGap.Kind.TRIM, TranscriptGap.Kind.UNANSWERED)
        }

        it("쓰지 못하면 들고 있다가 다음에 쓴다") {
            val saved = mutableListOf<Saved>()
            val recorder = TranscriptGapRecorder(sessionId, 3, repository(saved, failures = 1))

            recorder.add(TranscriptGap.Kind.NOT_SENT, 0, 1_000)
            recorder.flush()
            saved.size shouldBe 0

            recorder.flush()

            saved.single().endedAtMs shouldBe 1_000
        }

        // 저장은 id 가 채워진 새 모델을 돌려주고 넘긴 모델은 id 가 없는 채다 (APP-954)
        it("저장이 돌려준 모델을 이어 늘리고, 쓰는 사이 늘어난 끝도 그 모델로 옮겨 다시 쓴다") {
            val writes = mutableListOf<Triple<String?, Long, Long>>()
            lateinit var recorder: TranscriptGapRecorder
            val repository = mockk<TranscriptGapRepository> {
                every { save(any()) } answers {
                    val gap = firstArg<TranscriptGap>()
                    writes += Triple(gap.id, gap.startedAtMs, gap.endedAtMs)
                    val stored = TranscriptGap.restore(
                        gap.id ?: "0HZX2K7M9Q4GP",
                        sessionId,
                        3,
                        gap.kind,
                        gap.startedAtMs,
                        gap.endedAtMs,
                        java.time.Instant.EPOCH,
                        java.time.Instant.EPOCH,
                    )
                    // 쓰는 사이 늘어난 끝은 돌려받은 모델에 없다
                    if (writes.size == 1) recorder.add(TranscriptGap.Kind.TRIM, 1_000, 1_500)
                    stored
                }
            }
            recorder = TranscriptGapRecorder(sessionId, 3, repository)

            recorder.add(TranscriptGap.Kind.TRIM, 0, 1_000)
            recorder.flush()
            recorder.hasUnsaved() shouldBe true
            recorder.flush()
            recorder.add(TranscriptGap.Kind.TRIM, 1_500, 2_000)
            recorder.flush()

            writes shouldContainExactly listOf(
                Triple(null, 0L, 1_000L),
                Triple("0HZX2K7M9Q4GP", 0L, 1_500L),
                Triple("0HZX2K7M9Q4GP", 0L, 2_000L),
            )
            recorder.hasUnsaved() shouldBe false
        }

        it("닫힌 뒤에 온 공백은 곧바로 쓴다") {
            val saved = mutableListOf<Saved>()
            val recorder = TranscriptGapRecorder(sessionId, 3, repository(saved))
            recorder.close()

            recorder.add(TranscriptGap.Kind.UNANSWERED, 0, 800)

            saved.single().gap.kind shouldBe TranscriptGap.Kind.UNANSWERED
        }

        // codex 적대적 리뷰 2차 P2: 쓰는 동안 잠금을 쥐면, 늦은 조각을 받는 수신 스레드가 공백을 더하다 DB 를 기다리고, 그 뒤의
        // 오디오(S3 정본 경로)까지 멈춘다
        it("쓰는 동안에도 공백을 더하는 쪽은 기다리지 않고, 쓰는 사이 늘어난 구간은 다음에 쓴다") {
            val entered = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            val saved = mutableListOf<Saved>()
            val repository = mockk<TranscriptGapRepository> {
                every { save(any()) } answers {
                    entered.countDown()
                    release.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    firstArg<TranscriptGap>().also { saved += Saved(it, it.endedAtMs) }
                }
            }
            val recorder = TranscriptGapRecorder(sessionId, 3, repository)
            recorder.add(TranscriptGap.Kind.NOT_SENT, 0, 1_000)
            val flushing = Thread.ofVirtual().start { recorder.flush() }
            entered.await(5, java.util.concurrent.TimeUnit.SECONDS) shouldBe true

            val adding = Thread.ofVirtual().start { recorder.add(TranscriptGap.Kind.NOT_SENT, 1_000, 2_000) }

            adding.join(java.time.Duration.ofSeconds(2)) shouldBe true
            release.countDown()
            flushing.join()
            recorder.hasUnsaved() shouldBe true
            recorder.flush()
            saved.last().endedAtMs shouldBe 2_000
        }

        it("길이가 없는 구간은 남기지 않는다") {
            val saved = mutableListOf<Saved>()
            val recorder = TranscriptGapRecorder(sessionId, 3, repository(saved))

            recorder.add(TranscriptGap.Kind.NOT_SENT, 700, 700)
            recorder.add(TranscriptGap.Kind.NOT_SENT, 800, 600)
            recorder.flush()

            saved.size shouldBe 0
        }
    })
