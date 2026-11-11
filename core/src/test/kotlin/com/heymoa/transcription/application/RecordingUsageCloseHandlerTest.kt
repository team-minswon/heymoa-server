package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

class RecordingUsageCloseHandlerTest :
    DescribeSpec({
        it("집행 대상이 아닌 공간의 세션 닫힘·노트 삭제는 세션·오디오를 읽지 않고 사용량을 건드리지 않는다") {
            val sessions = mockk<TranscriptionSessionRepository>()
            val audioObjects = mockk<AudioObjectRepository>()
            val usage = mockk<RecordingUsagePort> { every { enforcesProject("P") } returns false }

            val handler = RecordingUsageCloseHandler(sessions, audioObjects, usage)
            handler.deleteReferences("N", "P", "U")
            handler.close(mockk(), "P")

            verify(exactly = 2) { usage.enforcesProject("P") }
            confirmVerified(sessions, audioObjects, usage)
        }
    })
