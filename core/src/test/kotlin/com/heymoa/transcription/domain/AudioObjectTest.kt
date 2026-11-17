package com.heymoa.transcription.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class AudioObjectTest :
    DescribeSpec({
        fun obj(session: String, epoch: Int, first: Int, last: Int, captureStart: Long = first * 1_600L) =
            AudioObject.create(
                transcriptionSessionId = session,
                objectSeq = first,
                epoch = epoch,
                s3Key = "notes/n/sessions/$session/$epoch-$first.pcm",
                bytes = (last - first + 1) * 3_200L,
                checksum = "c",
                firstChunkSeq = first,
                lastChunkSeq = last,
                captureStartSamples = captureStart,
            )

        fun List<AudioObject.Retained>.chunks() = map {
            "${it.source.transcriptionSessionId}:${it.source.epoch}:" +
                "${it.captureStartSamples / 1_600}..${it.captureEndSamples / 1_600 - 1}"
        }

        describe("같은 조각 번호가 두 부착에 걸치면") {
            it("겹친 조각만 새 에포크에서 쓰고 옛 오브젝트의 겹치지 않은 앞은 남긴다") {
                val older = obj("s", 1, 0, 49)
                val newer = obj("s", 2, 30, 59)

                AudioObject.retain(listOf(older, newer)).chunks() shouldContainExactly
                    listOf("s:1:0..29", "s:2:30..59")
            }

            it("가운데만 겹치면 옛 오브젝트의 앞과 뒤가 둘 다 남는다") {
                val older = obj("s", 1, 0, 59)
                val newer = obj("s", 2, 20, 39)

                AudioObject.retain(listOf(older, newer)).chunks() shouldContainExactly
                    listOf("s:1:0..19", "s:2:20..39", "s:1:40..59")
            }

            it("연쇄로 겹쳐도 모든 조각이 정확히 한 번 남는다") {
                val e1 = obj("s", 1, 0, 29)
                val e2 = obj("s", 2, 0, 49)
                val e3 = obj("s", 3, 30, 59)

                AudioObject.retain(listOf(e1, e2, e3)).chunks() shouldContainExactly
                    listOf("s:2:0..29", "s:3:30..59")
            }

            it("겹치지 않으면 에포크가 달라도 둘 다 쓴다") {
                val older = obj("s", 1, 0, 49)
                val newer = obj("s", 2, 50, 99)

                AudioObject.retain(listOf(older, newer)).chunks() shouldContainExactly
                    listOf("s:1:0..49", "s:2:50..99")
            }

            it("다른 세션의 번호와는 겨루지 않고 세션 순서를 지킨다") {
                val a = obj("a", 1, 0, 49)
                val b = obj("b", 2, 0, 49)

                AudioObject.retain(listOf(a, b)).chunks() shouldContainExactly listOf("a:1:0..49", "b:2:0..49")
            }
        }

        describe("S3 에 없는 소리는") {
            val chunk = 1_600L

            it("번호가 빈 자리를 양옆 오브젝트의 캡처 위치로 잰다") {
                AudioObject.missingSamples(listOf(obj("s", 1, 0, 9), obj("s", 1, 20, 29)), 0, 30 * chunk) shouldBe
                    10 * chunk
            }

            it("번호가 이어지면 캡처가 뛰어도 세지 않는다") {
                val objects = listOf(obj("s", 1, 0, 9), obj("s", 1, 10, 19, captureStart = 300 * chunk))
                AudioObject.missingSamples(objects, 0, 310 * chunk) shouldBe 0
            }

            it("받은 끝이 저장된 끝보다 뒤면 그 꼬리를 센다") {
                AudioObject.missingSamples(listOf(obj("s", 1, 0, 9)), 0, 15 * chunk) shouldBe 5 * chunk
            }

            it("원점을 알면 첫 오브젝트 앞의 빈 번호도 센다") {
                AudioObject.missingSamples(listOf(obj("s", 1, 5, 9)), 0, 10 * chunk) shouldBe 5 * chunk
            }

            it("에포크가 겹쳐 같은 번호를 두 번 올렸어도 빈칸이 아니다") {
                AudioObject.missingSamples(listOf(obj("s", 1, 0, 49), obj("s", 2, 30, 59)), 0, 60 * chunk) shouldBe 0
            }

            it("하나도 못 올렸으면 받은 소리 전부다") {
                AudioObject.missingSamples(emptyList(), 0, 60 * chunk) shouldBe 60 * chunk
                AudioObject.missingSamples(emptyList(), null, 60 * chunk) shouldBe 60 * chunk
            }

            it("저장이 확인된 번호까지의 빈칸은 세지 않는다") {
                val objects = listOf(obj("s", 1, 0, 9), obj("s", 1, 20, 29))
                AudioObject.missingSamples(objects, 0, 30 * chunk, storedThroughSeq = 19) shouldBe 0
            }

            it("빈 번호 자리는 빈 조각 수만큼의 최대 길이를 넘지 않는다") {
                val objects = listOf(obj("s", 1, 0, 0), obj("s", 1, 2, 2, captureStart = 60_100 * 16L))
                AudioObject.missingSamples(objects, 0, 0) shouldBe CaptureContract.MAX_FRAME_BYTES / 2L
            }
        }
    })
