package com.heymoa.diarization.application

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

/**
 * 시계도 스레드도 없다. 실행기를 손으로 진행하므로 「언제 도나」가 아니라 「무슨 순서로 도나」만 본다.
 */
class DiarizationAssemblyDrainerTest :
    DescribeSpec({
        /** 부를 때마다 미리 정한 답을 하나씩 꺼낸다. `false` 는 집을 잡이 없다는 뜻이다. */
        class Jobs(vararg answers: Boolean) {
            private val queue = ArrayDeque(answers.toList())
            var calls = 0

            fun assemble(): Boolean {
                calls++
                return queue.removeFirstOrNull() ?: false
            }
        }

        describe("깨우면") {
            it("일을 실행기에 얹기만 하고 그 자리에서 조립하지 않는다") {
                val executor = ManualExecutor()
                val jobs = Jobs(true)

                DiarizationAssemblyDrainer(executor, 2, jobs::assemble).wake()

                executor.pending.size shouldBe 1
                jobs.calls shouldBe 0
            }

            it("밀린 잡이 있으면 쉬지 않고 다음 잡을 집고, 없으면 멈춘다") {
                val executor = ManualExecutor()
                val jobs = Jobs(true, true, true)

                DiarizationAssemblyDrainer(executor, 2, jobs::assemble).wake()
                executor.runNext()

                jobs.calls shouldBe 4
                executor.pending.size shouldBe 0
            }

            it("집을 잡이 없으면 한 번만 묻고 멈춘다") {
                val executor = ManualExecutor()
                val jobs = Jobs()

                DiarizationAssemblyDrainer(executor, 2, jobs::assemble).wake()
                executor.runNext()

                jobs.calls shouldBe 1
            }
        }

        describe("동시 수는") {
            it("상한까지만 얹고 넘치는 깨움은 버린다 — 도는 것이 밀린 잡을 이미 집는다") {
                val executor = ManualExecutor()
                val drainer = DiarizationAssemblyDrainer(executor, 2, Jobs()::assemble)

                repeat(5) { drainer.wake() }

                executor.pending.size shouldBe 2
            }

            it("하나가 끝나면 자리가 비어 다음 깨움이 다시 얹는다") {
                val executor = ManualExecutor()
                val drainer = DiarizationAssemblyDrainer(executor, 1, Jobs()::assemble)

                drainer.wake()
                executor.runNext()
                drainer.wake()

                executor.pending.size shouldBe 1
            }
        }

        describe("실패하면") {
            it("조립이 예외를 던져도 자리를 돌려주어 다음 깨움이 다시 돈다") {
                val executor = ManualExecutor()
                var calls = 0
                val drainer = DiarizationAssemblyDrainer(executor, 1) {
                    calls++
                    if (calls == 1) error("DB 끊김") else false
                }

                drainer.wake()
                executor.runNext()
                drainer.wake()
                executor.runNext()

                calls shouldBe 2
            }

            it("실행기가 거절하면 던지지 않고 자리를 돌려준다 — 스케줄러가 다음 주기에 줍는다") {
                val executor = ManualExecutor()
                val drainer = DiarizationAssemblyDrainer(executor, 1, Jobs()::assemble)

                executor.reject = true
                drainer.wake()
                executor.reject = false
                drainer.wake()

                executor.pending.size shouldBe 1
            }
        }
    })
