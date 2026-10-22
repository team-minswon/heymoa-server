package com.heymoa.shared.application

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.slf4j.MDC

class LogContextTest :
    DescribeSpec({
        afterEach { MDC.clear() }

        describe("withLogContext 는") {
            it("블록 안에서만 싣고 끝나면 지운다") {
                val inside = withLogContext(LogContext.NOTE_ID to "0NOTE00000001") { MDC.get(LogContext.NOTE_ID) }

                inside shouldBe "0NOTE00000001"
                MDC.get(LogContext.NOTE_ID).shouldBeNull()
            }

            // 요청 안에서 부르면 바깥(요청)이 실어 둔 값이 있다. 지우기만 하면 요청의 남은 줄이 노트를 잃는다
            it("바깥에서 실어 둔 같은 키를 되돌린다") {
                MDC.put(LogContext.NOTE_ID, "0OUTER0000001")

                withLogContext(LogContext.NOTE_ID to "0INNER0000001") {
                    MDC.get(LogContext.NOTE_ID) shouldBe
                        "0INNER0000001"
                }

                MDC.get(LogContext.NOTE_ID) shouldBe "0OUTER0000001"
            }

            it("값이 null 인 키는 건드리지 않는다") {
                MDC.put(LogContext.USER_ID, "0USER00000001")

                withLogContext(LogContext.USER_ID to null) { MDC.get(LogContext.USER_ID) shouldBe "0USER00000001" }

                MDC.get(LogContext.USER_ID) shouldBe "0USER00000001"
            }

            // 스케줄러·큐 리스너 스레드는 재사용된다. 실패한 작업의 노트가 다음 작업 줄에 붙으면 안 된다
            it("블록이 던져도 지운다") {
                shouldThrow<IllegalStateException> {
                    withLogContext(LogContext.NOTE_ID to "0NOTE00000001") { error("실패") }
                }

                MDC.get(LogContext.NOTE_ID).shouldBeNull()
            }
        }
    })
