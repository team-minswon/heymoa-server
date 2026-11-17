package com.heymoa.diarization.application

import com.heymoa.diarization.domain.LabelAssignment
import com.heymoa.diarization.domain.SpeakerTarget
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteParticipantJoinHandler
import com.heymoa.shared.domain.ProjectView
import com.heymoa.transcription.application.dto.NoteTranscript
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verifyOrder

private const val NOTE_ID = "0HZX2K7M9Q4AB"
private const val CALLER_ID = "0HZX2K7M9Q4AC"
private const val TARGET_ID = "0HZX2K7M9Q4AD"
private const val PARTICIPANT_ID = "0HZX2K7M9Q4AP"
private const val LABEL = "A"

/** `speaker_assignments` INSERT 의 FK 검사가 노트에 `FOR KEY SHARE` 를 잡습니다. 노트를 먼저 잠그지 않으면 참여자 교체와 반대로 물려 데드락이 납니다. */
class AssignNoteSpeakerServiceTest :
    DescribeSpec({
        lateinit var accessHandler: NoteAccessHandler
        lateinit var joinHandler: NoteParticipantJoinHandler
        lateinit var assignmentRepository: SpeakerAssignmentRepository
        lateinit var segmentAssignmentRepository: SegmentSpeakerAssignmentRepository
        lateinit var diarizationView: DiarizationViewHandler
        lateinit var service: AssignNoteSpeakerService

        beforeEach {
            accessHandler = mockk(relaxed = true)
            joinHandler = mockk()
            assignmentRepository = mockk(relaxed = true)
            segmentAssignmentRepository = mockk(relaxed = true)
            diarizationView = mockk()
            service = AssignNoteSpeakerService(
                accessHandler,
                AssignSpeakerLabelHandler(
                    SpeakerTargetHandler(joinHandler),
                    assignmentRepository,
                    segmentAssignmentRepository,
                ),
                diarizationView,
            )

            val speaker = mockk<NoteTranscript.Diarization.Speaker>()
            every { speaker.label } returns LABEL
            every { diarizationView.of(NOTE_ID) } returns
                NoteTranscript.Diarization(NoteTranscript.Diarization.Status.MAPPED, listOf(speaker))
            every { accessHandler.requireNoteProjectForUpdate(CALLER_ID, NOTE_ID) } returns
                ProjectView(id = "0HZX2K7M9Q4AB", workspaceId = "0HZX2K7M9Q4AW", name = "프로젝트", approvalVersion = 0)
            every { assignmentRepository.findByNoteIdAndSpeakerLabel(NOTE_ID, LABEL) } returns null
            every { joinHandler.resolveOrJoin(CALLER_ID, NOTE_ID, TARGET_ID) } returns PARTICIPANT_ID
            every { joinHandler.resolveOrJoinGuest(CALLER_ID, NOTE_ID, TARGET_ID) } returns PARTICIPANT_ID
        }

        describe("라벨 전체 지정") {
            it("계정으로 가리키면 개별 지정을 지우기 전에 노트를 잠근다") {
                service(CALLER_ID, NOTE_ID, LABEL, LabelAssignment.To(SpeakerTarget.User(TARGET_ID)))

                verifyOrder {
                    accessHandler.requireNoteProjectForUpdate(CALLER_ID, NOTE_ID)
                    segmentAssignmentRepository.deleteByNoteIdAndSpeakerLabel(NOTE_ID, LABEL)
                }
            }

            it("임시 참여자로 가리켜도 마찬가지다") {
                service(CALLER_ID, NOTE_ID, LABEL, LabelAssignment.To(SpeakerTarget.Guest(TARGET_ID)))

                verifyOrder {
                    accessHandler.requireNoteProjectForUpdate(CALLER_ID, NOTE_ID)
                    segmentAssignmentRepository.deleteByNoteIdAndSpeakerLabel(NOTE_ID, LABEL)
                }
            }

            it("참여 기록으로 가리켜도 노트를 먼저 잠근다") {
                every { joinHandler.resolveExisting(CALLER_ID, NOTE_ID, PARTICIPANT_ID) } returns
                    PARTICIPANT_ID

                service(CALLER_ID, NOTE_ID, LABEL, LabelAssignment.To(SpeakerTarget.Participant(PARTICIPANT_ID)))

                verifyOrder {
                    accessHandler.requireNoteProjectForUpdate(CALLER_ID, NOTE_ID)
                    segmentAssignmentRepository.deleteByNoteIdAndSpeakerLabel(NOTE_ID, LABEL)
                }
            }

            it("「이름 안 붙임」으로 확정해도 마찬가지다") {
                service(CALLER_ID, NOTE_ID, LABEL, LabelAssignment.NotAnAttendee)

                verifyOrder {
                    accessHandler.requireNoteProjectForUpdate(CALLER_ID, NOTE_ID)
                    segmentAssignmentRepository.deleteByNoteIdAndSpeakerLabel(NOTE_ID, LABEL)
                }
            }
        }
    })
