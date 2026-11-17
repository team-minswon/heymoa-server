package com.heymoa.diarization.application

import com.heymoa.diarization.application.event.DiarizationFailedEvent
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.note.application.RecordNoteProductEventHandler
import com.heymoa.shared.application.ProductEventName
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.mockk
import io.mockk.verify
import org.springframework.context.ApplicationEventPublisher
import java.time.Instant

class ConcludeDiarizationJobHandlerTest :
    DescribeSpec({
        describe("제출 도중 끊겨 실패로 마감된 잡을 기록하면") {
            it("다른 실패처럼 실패 이벤트와 submit_lost 제품 사건을 낸다") {
                val events = mockk<ApplicationEventPublisher>(relaxed = true)
                val productEvent = mockk<RecordNoteProductEventHandler>(relaxed = true)
                val job = DiarizationJob.create("0000000000001").apply {
                    startAssembling("owner-1", Instant.parse("2026-09-29T00:15:00Z"))
                    recordMerged("k", 8_000, false)
                    beginSubmit("owner-1")
                    interrupt("owner-1", "종료")
                }

                ConcludeDiarizationJobHandler(
                    mockk(relaxed = true),
                    mockk(relaxed = true),
                    mockk(relaxed = true),
                    events,
                    productEvent,
                ).recordInterruptedSubmitFailure(job)

                verify { events.publishEvent(DiarizationFailedEvent("0000000000001")) }
                verify {
                    productEvent(
                        ProductEventName.DIARIZATION_FAILED,
                        "0000000000001",
                        null,
                        mapOf("reason" to "submit_lost"),
                    )
                }
            }
        }
    })
