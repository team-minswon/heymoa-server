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

/**
 * **락 순서만 본다.** 값 검증은 [AssignNoteSpeakerServiceIT]가 진짜 Postgres에서 한다.
 *
 * 이 경로는 **자식을 먼저 지우고 부모를 쓴다** — 라벨의 발화 단위 지정을 지운 뒤
 * `speaker_assignments`를 쓰고, 그 INSERT의 FK 검사가 노트에 `FOR KEY SHARE`를 잡는다.
 * 노트를 안 잠그면 참여자 전체 교체(노트를 먼저 잠그고 참여자를 CASCADE로 지운다)와 정확히
 * 반대로 물려 PostgreSQL이 한쪽을 죽인다. **재현이 안 되는 실패**라 순서를 여기서 못 박는다.
 *
 * [AssignSegmentSpeakerServiceTest]가 발화 단위 경로에 같은 것을 건다 — 한쪽만 고치면
 * 다른 경로로 같은 500이 남는다.
 */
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
            // **핸들러는 진짜를 쓴다.** 이 테스트가 보는 것은 잠금과 삭제의 **순서**이고,
            // 그 순서는 서비스와 핸들러의 경계를 가로지른다. 핸들러까지 목으로 두면 지키려던
            // 것이 사라진다.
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

            // 참여 기록으로 가리키면 새 참여자를 안 넣지만, 지정 행 자체가 note_id FK 를
            // 가지므로 INSERT 의 FK 검사가 노트를 잠근다. 순서는 같아야 한다
            it("참여 기록으로 가리켜도 노트를 먼저 잠근다") {
                // 참여 기록 경로도 이제 핸들러를 지난다 — 임시 참여자 것이면 그 행을 잠근다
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
