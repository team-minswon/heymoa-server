package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalTranscriptSegmentProjection
import com.heymoa.diarization.application.DiarizationViewHandler
import com.heymoa.note.application.NoteParticipantHandler
import com.heymoa.note.application.dto.NoteParticipantInfo
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

class AgentSpeakerHandlerTest :
    DescribeSpec({
        it("동명이인 계정과 손님을 합치지 않고 개별 지정이 라벨 지정보다 우선한다") {
            val diarization = mockk<DiarizationViewHandler>()
            val participants = mockk<NoteParticipantHandler>()
            val handler = AgentSpeakerHandler(diarization, participants)
            val people = listOf(
                NoteParticipantInfo("p1", "user1", null, "같은 이름", null, null),
                NoteParticipantInfo("p2", null, "guest1", "같은 이름", null, null),
                NoteParticipantInfo("p3", "user2", null, "직접 지정", null, null),
            )
            every { diarization.labelAssignments("note", setOf("S1", "S2", "S3")) } returns
                mapOf("S1" to "p1", "S2" to "p2")
            every { participants.resolve("note", setOf("p1", "p2", "p3", "gone")) } returns people
            fun segment(id: String, label: String, direct: String? = null) = InternalTranscriptSegmentProjection(
                id,
                1,
                "원문",
                0,
                1,
                Instant.EPOCH,
                label,
                direct,
            )
            val result = handler.read(
                "note",
                listOf(
                    segment("a", "S1"),
                    segment("b", "S2"),
                    segment("c", "S1", "p3"),
                    segment("d", "S3"),
                    segment("e", "S1", "gone"),
                ),
            )
            result.getValue("a").userId shouldBe "user1"
            result.getValue("b").guestId shouldBe "guest1"
            result.getValue("c").userId shouldBe "user2"
            result.getValue("d").label shouldBe "S3"
            result.getValue("d").participantId shouldBe null
            result.getValue("e").userId shouldBe "user1"
            verify(exactly = 1) { participants.resolve("note", setOf("p1", "p2", "p3", "gone")) }
        }
    })
