package com.heymoa.diarization.application

import com.heymoa.diarization.domain.SpeakerTarget
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteParticipantJoinHandler
import com.heymoa.shared.domain.ProjectView
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verifyOrder

private const val NOTE_ID = "0HZX2K7M9Q4AB"
private const val CALLER_ID = "0HZX2K7M9Q4AC"
private const val TARGET_ID = "0HZX2K7M9Q4AD"
private const val SEGMENT_ID = "0HZX2K7M9Q4AS"
private const val PARTICIPANT_ID = "0HZX2K7M9Q4AP"

class AssignSegmentSpeakerServiceTest :
    DescribeSpec({
        lateinit var accessHandler: NoteAccessHandler
        lateinit var joinHandler: NoteParticipantJoinHandler
        lateinit var segmentRepository: TranscriptSegmentRepository
        lateinit var assignmentRepository: SegmentSpeakerAssignmentRepository
        lateinit var service: AssignSegmentSpeakerService
        lateinit var unassign: UnassignSegmentSpeakerService

        beforeEach {
            accessHandler = mockk(relaxed = true)
            joinHandler = mockk()
            segmentRepository = mockk()
            assignmentRepository = mockk(relaxed = true)
            val lock = LockDiarizedSegmentHandler(accessHandler, segmentRepository)
            service = AssignSegmentSpeakerService(lock, SpeakerTargetHandler(joinHandler), assignmentRepository)
            unassign = UnassignSegmentSpeakerService(lock, assignmentRepository)

            val segment = mockk<TranscriptSegment>()
            every { segment.speakerLabel } returns "A"
            every { segmentRepository.findByNoteIdAndIdForUpdate(NOTE_ID, SEGMENT_ID) } returns segment
            every { assignmentRepository.findBySegmentId(SEGMENT_ID) } returns null
            every { accessHandler.requireNoteProjectForUpdate(CALLER_ID, NOTE_ID) } returns
                ProjectView(id = "0HZX2K7M9Q4AB", workspaceId = "0HZX2K7M9Q4AW", name = "프로젝트", approvalVersion = 0)
            every { joinHandler.resolveOrJoin(CALLER_ID, NOTE_ID, TARGET_ID) } returns PARTICIPANT_ID
            every { joinHandler.resolveOrJoinGuest(CALLER_ID, NOTE_ID, TARGET_ID) } returns PARTICIPANT_ID
        }

        describe("참여자를 함께 넣을 수 있는 요청") {
            it("계정으로 가리키면 발화보다 노트를 먼저 잠근다") {
                service(CALLER_ID, NOTE_ID, SEGMENT_ID, SpeakerTarget.User(TARGET_ID))

                verifyOrder {
                    accessHandler.requireNoteProjectForUpdate(CALLER_ID, NOTE_ID)
                    segmentRepository.findByNoteIdAndIdForUpdate(NOTE_ID, SEGMENT_ID)
                }
            }

            it("임시 참여자로 가리켜도 마찬가지다") {
                service(CALLER_ID, NOTE_ID, SEGMENT_ID, SpeakerTarget.Guest(TARGET_ID))

                verifyOrder {
                    accessHandler.requireNoteProjectForUpdate(CALLER_ID, NOTE_ID)
                    segmentRepository.findByNoteIdAndIdForUpdate(NOTE_ID, SEGMENT_ID)
                }
            }
        }

        describe("참여자를 안 넣는 요청") {
            it("참여 기록으로 가리켜도 노트를 먼저 잠근다") {
                every { joinHandler.resolveExisting(CALLER_ID, NOTE_ID, PARTICIPANT_ID) } returns
                    PARTICIPANT_ID

                service(CALLER_ID, NOTE_ID, SEGMENT_ID, SpeakerTarget.Participant(PARTICIPANT_ID))

                verifyOrder {
                    accessHandler.requireNoteProjectForUpdate(CALLER_ID, NOTE_ID)
                    segmentRepository.findByNoteIdAndIdForUpdate(NOTE_ID, SEGMENT_ID)
                }
            }

            it("개별 지정 해제도 마찬가지다") {
                unassign(CALLER_ID, NOTE_ID, SEGMENT_ID)

                verifyOrder {
                    accessHandler.requireNoteProjectForUpdate(CALLER_ID, NOTE_ID)
                    segmentRepository.findByNoteIdAndIdForUpdate(NOTE_ID, SEGMENT_ID)
                }
            }
        }
    })
