package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

class RecordingUsageNoteDeletionCleanupTest :
    DescribeSpec({
        it("집행 대상이 아닌 공간의 노트 삭제는 세션·오디오를 읽지 않고 사용량을 건드리지 않는다") {
            val sessions = mockk<TranscriptionSessionRepository>()
            val audioObjects = mockk<AudioObjectRepository>()
            val usage = mockk<RecordingUsagePort> { every { enforcesProject("P") } returns false }

            RecordingUsageNoteDeletionCleanup(sessions, audioObjects, usage).deleteReferences("N", "P", "U")

            verify(exactly = 1) { usage.enforcesProject("P") }
            confirmVerified(sessions, audioObjects, usage)
        }
    })
