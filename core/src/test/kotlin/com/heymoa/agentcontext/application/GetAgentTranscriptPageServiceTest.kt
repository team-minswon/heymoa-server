package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalTranscriptUpdateProjection
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.shared.infra.AgentQueryProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

class GetAgentTranscriptPageServiceTest :
    DescribeSpec({
        val transcripts = mockk<InternalTranscriptSyncQueryDao>()
        val properties = AgentQueryProperties(defaultLimit = 2, maxLimit = 3, transcriptPageSize = 7)
        val service = GetAgentTranscriptPageService(transcripts, properties, mockk(relaxed = true))
        val noteId = "0HZX2K7M9Q4AD"

        beforeTest { clearMocks(transcripts) }

        describe("전체 전사를 읽으면") {
            it("설정한 전사 페이지 크기를 사용하고 빈 원문 경계 0을 유지한다") {
                every { transcripts.findUpdate(noteId) } returns InternalTranscriptUpdateProjection(noteId, 0, false)
                every { transcripts.findSegmentsAfter(noteId, 0, 8, 0) } returns emptyList()
                val page = service(noteId, 0, null, null)
                page.throughSequence shouldBe 0
                page.hasMore shouldBe false
                page.nextAfterSequence shouldBe null
                verify(exactly = 1) { transcripts.findSegmentsAfter(noteId, 0, 8, 0) }
            }

            it("상한 없이 이어 읽거나 음수 위치와 페이지 최대값을 넘으면 원본 조회 전에 거절한다") {
                listOf(Triple(1L, null, 1), Triple(-1L, 0L, 1), Triple(0L, null, 8), Triple(2L, 1L, 1))
                    .forEach { (after, through, limit) ->
                        shouldThrow<AgentQueryInvalidException> { service(noteId, after, through, limit) }
                    }
                verify(exactly = 0) { transcripts.findUpdate(any()) }
            }

            it("현재 원본보다 뒤의 끝 순번을 요청하면 거절한다") {
                every { transcripts.findUpdate(noteId) } returns InternalTranscriptUpdateProjection(noteId, 3, false)
                shouldThrow<AgentQueryInvalidException> { service(noteId, 0, 4, 1) }
                verify(exactly = 0) { transcripts.findSegmentsAfter(any(), any(), any(), any()) }
            }
        }
    })
