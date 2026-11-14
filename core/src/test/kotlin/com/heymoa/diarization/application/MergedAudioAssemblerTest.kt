package com.heymoa.diarization.application

import com.heymoa.diarization.domain.MergePlan
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.system.measureTimeMillis

private const val PREFETCH = 3

/**
 * S3 처럼 굴려고 **여는 데 시간이 들고, 그 기다림은 인터럽트로 깨진다.** 동시에 열린 수와
 * 닫히지 않은 스트림을 센다. [delayMs] 가 키마다 달라 완료 순서가 plan 순서와 어긋난다.
 */
private class SlowSource(
    private val objects: Map<String, ByteArray>,
    private val delayMs: (String) -> Long,
    private val failOn: String? = null,
    private val entered: CountDownLatch? = null,
) : MergedAudioSource {
    val inFlight = AtomicInteger()
    val maxInFlight = AtomicInteger()
    val opened: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val closed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override fun open(key: String): InputStream {
        opened += key
        maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
        try {
            entered?.countDown()
            Thread.sleep(delayMs(key))
            if (key == failOn) throw IOException("S3 가 끊겼습니다: $key")
        } catch (e: Exception) {
            inFlight.decrementAndGet()
            closed += key
            throw e
        }
        return object : FilterInputStream(ByteArrayInputStream(objects.getValue(key))) {
            override fun close() {
                if (closed.add(key)) inFlight.decrementAndGet()
            }
        }
    }
}

/**
 * 조각을 잇고 **크기를 검산한다.**
 *
 * 검산이 없으면 조각 하나가 빠진 짧은 합본을 정상으로 제출하고, 그 뒤 turn 좌표가
 * **통째로 밀린다.** 값이 있고 그럴듯해서 아무도 못 알아챈다.
 */
class MergedAudioAssemblerTest :
    DescribeSpec({
        class FakeSource(private val objects: Map<String, ByteArray>) : MergedAudioSource {
            override fun open(key: String): InputStream =
                ByteArrayInputStream(requireNotNull(objects[key]) { "없는 키: $key" })
        }

        fun piece(key: String, captureStart: Long, samples: Long) = MergePlan.Piece(key, captureStart, samples)

        describe("MergedAudioAssembler") {
            it("조각을 세션 순서 · 캡처 순서로 이어 붙인다") {
                val source = FakeSource(
                    mapOf("a" to byteArrayOf(1, 0), "b" to byteArrayOf(2, 0), "c" to byteArrayOf(3, 0)),
                )
                val sink = ByteArrayOutputStream()
                val plan = MergePlan.of(
                    listOf(
                        // 조회 순서가 뒤집혀 와도 캡처 순서로 세워진다
                        MergePlan.Part("s1", 0, listOf(piece("b", 100, 1), piece("a", 0, 1))),
                        MergePlan.Part("s2", 1_000, listOf(piece("c", 0, 1))),
                    ),
                )

                val written = MergedAudioAssembler(source, PREFETCH).assemble(plan, sink)

                sink.toByteArray().toList() shouldBe listOf<Byte>(1, 0, 2, 0, 3, 0)
                written shouldBe 6L
            }

            it("두 부착이 겹쳐 오브젝트 일부만 쓰는 조각은 그 구간의 바이트만 잇는다") {
                val source = FakeSource(mapOf("a" to byteArrayOf(1, 0, 2, 0, 3, 0), "b" to byteArrayOf(4, 0)))
                val sink = ByteArrayOutputStream()
                val plan = MergePlan.of(
                    listOf(
                        MergePlan.Part(
                            "s1",
                            0,
                            listOf(
                                MergePlan.Piece("a", 10, 2, offsetSamples = 1, objectSamples = 3),
                                piece("b", 12, 1),
                            ),
                        ),
                    ),
                )

                val written = MergedAudioAssembler(source, PREFETCH).assemble(plan, sink)

                sink.toByteArray().toList() shouldBe listOf<Byte>(2, 0, 3, 0, 4, 0)
                written shouldBe 6L
            }

            it("일부만 쓰는 조각도 S3 오브젝트 전체 크기를 행과 대조한다") {
                val source = FakeSource(mapOf("a" to byteArrayOf(1, 0, 2, 0)))
                val plan = MergePlan.of(
                    listOf(MergePlan.Part("s1", 0, listOf(MergePlan.Piece("a", 0, 1, objectSamples = 3)))),
                )

                shouldThrow<MergedAudioSizeMismatchException> {
                    MergedAudioAssembler(source, PREFETCH).assemble(plan, ByteArrayOutputStream())
                }
            }

            it("S3 가 준 바이트가 행과 다르면 중단한다") {
                // 행은 1샘플(2바이트)이라는데 4바이트가 왔다. 합계가 우연히 맞아도 경계가 밀려 있다
                val source = FakeSource(mapOf("a" to byteArrayOf(1, 0, 9, 9)))
                val plan = MergePlan.of(listOf(MergePlan.Part("s1", 0, listOf(piece("a", 0, 1)))))

                shouldThrow<MergedAudioSizeMismatchException> {
                    MergedAudioAssembler(source, PREFETCH).assemble(plan, ByteArrayOutputStream())
                }
            }

            it("조각이 짧으면 합본 크기 검산에서 중단한다") {
                // 기대 = Σ samples × 2. 모자라면 조립이 조각을 빠뜨린 것이다
                val source = FakeSource(mapOf("a" to byteArrayOf(1, 0)))
                val plan = MergePlan.of(listOf(MergePlan.Part("s1", 0, listOf(piece("a", 0, 1), piece("없음", 100, 1)))))

                shouldThrow<Exception> {
                    MergedAudioAssembler(source, PREFETCH).assemble(plan, ByteArrayOutputStream())
                }
            }
        }

        describe("조각을 미리 받을 때") {
            val keys = (0 until 10).map { "k$it" }
            val objects = keys.associateWith { byteArrayOf(it.drop(1).toByte(), 0) }
            val plan = MergePlan.of(
                listOf(MergePlan.Part("s1", 0, keys.mapIndexed { i, key -> piece(key, i * 100L, 1) })),
            )

            it("늦게 끝난 조각도 plan 순서대로 잇는다") {
                // 앞 조각일수록 늦게 끝난다
                val source = SlowSource(objects, delayMs = { key -> 60L - key.drop(1).toLong() * 5 })
                val sink = ByteArrayOutputStream()

                MergedAudioAssembler(source, PREFETCH).assemble(plan, sink)

                sink.toByteArray().toList() shouldBe keys.flatMap { listOf(it.drop(1).toByte(), 0) }
            }

            it("동시에 여는 수가 설정값까지 차고 넘지 않는다") {
                val source = SlowSource(objects, delayMs = { 30L })

                MergedAudioAssembler(source, PREFETCH).assemble(plan, ByteArrayOutputStream())

                source.maxInFlight.get() shouldBe PREFETCH
                source.closed shouldBe source.opened
            }

            it("기다리던 스레드가 인터럽트되면 기다리던 조각까지 끊는다") {
                // 배포 종료가 스케줄러 스레드를 인터럽트하는 경우다
                val entered = CountDownLatch(PREFETCH)
                val source = SlowSource(objects, delayMs = { 5_000L }, entered = entered)
                val result = AtomicReference<Result<Long>>()
                val worker =
                    Thread {
                        result.set(
                            runCatching {
                                MergedAudioAssembler(source, PREFETCH).assemble(plan, ByteArrayOutputStream())
                            },
                        )
                    }

                worker.start()
                try {
                    entered.await(5, TimeUnit.SECONDS) shouldBe true
                    val elapsed = measureTimeMillis {
                        worker.interrupt()
                        worker.join(10_000)
                    }

                    worker.isAlive shouldBe false
                    requireNotNull(result.get()).exceptionOrNull().shouldBeInstanceOf<InterruptedException>()
                    elapsed shouldBeLessThan 2_000L
                    source.inFlight.get() shouldBe 0
                    source.closed shouldBe source.opened
                } finally {
                    worker.interrupt()
                    worker.join(10_000)
                }
            }

            it("하나가 실패하면 그 예외가 올라오고 받던 것은 끊고 뒤는 안 연다") {
                val source = SlowSource(
                    objects,
                    delayMs = { key -> if (key == "k0") 10L else 5_000L },
                    failOn = "k0",
                )

                val elapsed = measureTimeMillis {
                    val thrown = shouldThrow<IOException> {
                        MergedAudioAssembler(source, PREFETCH).assemble(plan, ByteArrayOutputStream())
                    }
                    thrown.message shouldBe "S3 가 끊겼습니다: k0"
                }

                // 받던 조각의 5초를 기다렸다면 끊지 못한 것이다
                elapsed shouldBeLessThan 2_000L
                source.inFlight.get() shouldBe 0
                source.closed shouldBe source.opened
                source.opened.size shouldBe PREFETCH
            }
        }
    })
