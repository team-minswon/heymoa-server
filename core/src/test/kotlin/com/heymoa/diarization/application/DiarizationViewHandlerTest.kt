package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.AssignedSpeakerProjection
import com.heymoa.diarization.application.dto.DiarizationJobStatusProjection
import com.heymoa.diarization.application.dto.SpeakerSegmentProjection
import com.heymoa.diarization.application.dto.SpeakerTurnProjection
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.transcription.application.dto.NoteTranscript.Diarization.Status
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

/**
 * 화자 패널의 값이 무엇에서 나오는지. DB 가 주는 행 순서를 목이 정하므로, 「행 순서와 무관하게
 * 같은 답」을 IT 와 달리 **빨갛게 만들 수 있다.** 조회와 엔티티 적재는 [DiarizationViewHandlerIT] 가 본다.
 */
class DiarizationViewHandlerTest :
    DescribeSpec({
        val noteId = "0HZX2K7M9Q4AN"
        val jobId = "0HZX2K7M9Q4AJ"
        val viewQuery = mockk<DiarizationViewQueryDao>()
        val assignments = mockk<SpeakerAssignmentRepository>()
        val handler = DiarizationViewHandler(viewQuery, assignments)

        fun segment(id: String, label: String, start: Long, end: Long) = SpeakerSegmentProjection(id, label, start, end)

        fun mapped(
            turns: List<SpeakerTurnProjection>,
            segments: List<SpeakerSegmentProjection>,
            assigned: List<AssignedSpeakerProjection> = emptyList(),
        ) {
            every { viewQuery.jobStatus(noteId) } returns
                DiarizationJobStatusProjection(jobId, DiarizationStage.AWAITING_REVIEW, DiarizationOutcome.SUCCEEDED)
            every { viewQuery.turns(jobId) } returns turns
            every { viewQuery.labeledSegments(noteId) } returns segments
            every { assignments.findAssignedByNoteId(noteId) } returns assigned
        }

        describe("상태는") {
            it("잡이 없으면 요청 전이다") {
                every { viewQuery.jobStatus(noteId) } returns null
                handler.of(noteId).status shouldBe Status.NOT_REQUESTED
            }

            // AWAITING_REVIEW + FAILED 가 정상 조합이다. 단계만 보면 실패한 회의가 성공으로 보인다.
            listOf(
                Triple(DiarizationStage.AWAITING_REVIEW, DiarizationOutcome.FAILED, Status.FAILED),
                Triple(DiarizationStage.READY, null, Status.ASSEMBLING),
                Triple(DiarizationStage.ASSEMBLING, null, Status.ASSEMBLING),
                Triple(DiarizationStage.SUBMITTED, null, Status.SUBMITTED),
            ).forEach { (stage, outcome, expected) ->
                it("$stage + $outcome 은 $expected 이고 화자를 안 싣는다") {
                    every { viewQuery.jobStatus(noteId) } returns DiarizationJobStatusProjection(jobId, stage, outcome)
                    handler.of(noteId).status shouldBe expected
                    handler.of(noteId).speakers shouldBe emptyList()
                }
            }
        }

        describe("화자는") {
            it("말한 시간이 긴 순서로 오고 발화 수는 그 화자가 붙은 발화에서 센다") {
                mapped(
                    turns = listOf(
                        SpeakerTurnProjection("A", 0, 1_000),
                        SpeakerTurnProjection("B", 1_000, 3_000),
                        SpeakerTurnProjection("B", 3_000, 5_000),
                    ),
                    segments = listOf(segment("s1", "A", 0, 900), segment("s2", "B", 1_000, 4_800)),
                )

                val speakers = handler.of(noteId).speakers

                speakers.map { Triple(it.label, it.speakingMs, it.segmentCount) } shouldBe
                    listOf(Triple("B", 4_000L, 1), Triple("A", 1_000L, 1))
            }

            it("가장 긴 발화가 대표다") {
                mapped(
                    turns = listOf(SpeakerTurnProjection("A", 0, 9_000)),
                    segments = listOf(
                        segment("short", "A", 0, 100),
                        segment("long", "A", 1_000, 5_000),
                        segment("mid", "A", 6_000, 6_200),
                    ),
                )

                handler.of(noteId).speakers.single().representativeSegmentId shouldBe "long"
            }

            // `maxByOrNull` 은 동점에서 먼저 온 행을 고르므로 DB 행 순서가 화면에 샌다 (APP-680 리뷰).
            it("길이가 같으면 행 순서와 무관하게 먼저 말한 발화가 대표다") {
                val early = segment("early", "A", 1_000, 1_500)
                val late = segment("late", "A", 5_000, 5_500)
                listOf(listOf(early, late), listOf(late, early)).forEach { rows ->
                    mapped(turns = listOf(SpeakerTurnProjection("A", 0, 9_000)), segments = rows)
                    handler.of(noteId).speakers.single().representativeSegmentId shouldBe "early"
                }
            }

            it("붙은 발화가 없는 화자는 대표가 빈 값이다") {
                mapped(turns = listOf(SpeakerTurnProjection("A", 0, 1_000)), segments = emptyList())

                val speaker = handler.of(noteId).speakers.single()
                speaker.segmentCount shouldBe 0
                speaker.representativeSegmentId shouldBe ""
            }

            // 행이 있다는 것 자체가 「사람이 답했다」이다. 「참석자 아님」(participantId=null)도 확정이다.
            it("사람이 답한 화자만 확정이고 참석자 아님도 확정이다") {
                mapped(
                    turns = listOf(
                        SpeakerTurnProjection("A", 0, 3_000),
                        SpeakerTurnProjection("B", 3_000, 5_000),
                        SpeakerTurnProjection("C", 5_000, 6_000),
                    ),
                    segments = emptyList(),
                    assigned = listOf(
                        AssignedSpeakerProjection("A", "0HZX2K7M9Q4AP", "홍길동"),
                        AssignedSpeakerProjection("B", null, null),
                    ),
                )

                handler.of(noteId).speakers.map { Triple(it.label, it.assignedName, it.confirmed) } shouldBe
                    listOf(Triple("A", "홍길동", true), Triple("B", null, true), Triple("C", null, false))
            }
        }

        // 외부 에이전트가 전사를 한 쪽씩 읽을 때 쓴다(APP-843). 쪽마다 화자 패널을 다시 조립하면 긴 회의에서 이어 읽기가 부하를 못 줄인다
        describe("라벨 지정만 읽을 때") {
            it("화자 분리가 끝났으면 라벨 → 참석자이고 turn 과 라벨 붙은 발화는 읽지 않는다") {
                mapped(
                    turns = emptyList(),
                    segments = emptyList(),
                    assigned = listOf(
                        AssignedSpeakerProjection("A", "P1", "홍길동"),
                        AssignedSpeakerProjection("B", null, null),
                    ),
                )
                // 목은 스펙 전체가 같이 쓴다 — 앞 시험이 남긴 호출 기록만 비운다
                clearMocks(viewQuery, answers = false, recordedCalls = true, childMocks = false, exclusionRules = false)

                handler.labelAssignments(noteId) shouldBe mapOf("A" to "P1", "B" to null)
                verify(exactly = 0) { viewQuery.turns(any()) }
                verify(exactly = 0) { viewQuery.labeledSegments(any()) }
            }

            it("화자 분리가 끝나지 않았으면 없다") {
                every { viewQuery.jobStatus(noteId) } returns
                    DiarizationJobStatusProjection(jobId, DiarizationStage.SUBMITTED, null)

                handler.labelAssignments(noteId) shouldBe null
            }
        }
    })
