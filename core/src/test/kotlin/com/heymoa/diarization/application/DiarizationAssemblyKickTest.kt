package com.heymoa.diarization.application

import com.heymoa.diarization.application.event.DiarizationJobCreatedEvent
import com.heymoa.support.diarization.ManualExecutor
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class DiarizationAssemblyKickTest :
    DescribeSpec({
        describe("잡이 만들어졌다는 알림을 받으면") {
            it("조립 실행기를 깨운다") {
                val executor = ManualExecutor()
                val kick = DiarizationAssemblyKick(DiarizationAssemblyDrainer(executor, 2) { false })

                kick.on(DiarizationJobCreatedEvent("note-1", "job-1"))

                executor.pending.size shouldBe 1
            }
        }
    })
