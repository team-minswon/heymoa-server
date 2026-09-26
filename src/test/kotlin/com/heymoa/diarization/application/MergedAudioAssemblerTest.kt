package com.heymoa.diarization.application

import com.heymoa.diarization.domain.MergePlan
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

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

                val written = MergedAudioAssembler(source).assemble(plan, sink)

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

                val written = MergedAudioAssembler(source).assemble(plan, sink)

                sink.toByteArray().toList() shouldBe listOf<Byte>(2, 0, 3, 0, 4, 0)
                written shouldBe 6L
            }

            it("일부만 쓰는 조각도 S3 오브젝트 전체 크기를 행과 대조한다") {
                val source = FakeSource(mapOf("a" to byteArrayOf(1, 0, 2, 0)))
                val plan = MergePlan.of(
                    listOf(MergePlan.Part("s1", 0, listOf(MergePlan.Piece("a", 0, 1, objectSamples = 3)))),
                )

                shouldThrow<MergedAudioSizeMismatchException> {
                    MergedAudioAssembler(source).assemble(plan, ByteArrayOutputStream())
                }
            }

            it("S3 가 준 바이트가 행과 다르면 중단한다") {
                // 행은 1샘플(2바이트)이라는데 4바이트가 왔다. 합계가 우연히 맞아도 경계가 밀려 있다
                val source = FakeSource(mapOf("a" to byteArrayOf(1, 0, 9, 9)))
                val plan = MergePlan.of(listOf(MergePlan.Part("s1", 0, listOf(piece("a", 0, 1)))))

                shouldThrow<MergedAudioSizeMismatchException> {
                    MergedAudioAssembler(source).assemble(plan, ByteArrayOutputStream())
                }
            }

            it("조각이 짧으면 합본 크기 검산에서 중단한다") {
                // 기대 = Σ samples × 2. 모자라면 조립이 조각을 빠뜨린 것이다
                val source = FakeSource(mapOf("a" to byteArrayOf(1, 0)))
                val plan = MergePlan.of(listOf(MergePlan.Part("s1", 0, listOf(piece("a", 0, 1), piece("없음", 100, 1)))))

                shouldThrow<Exception> { MergedAudioAssembler(source).assemble(plan, ByteArrayOutputStream()) }
            }
        }
    })
