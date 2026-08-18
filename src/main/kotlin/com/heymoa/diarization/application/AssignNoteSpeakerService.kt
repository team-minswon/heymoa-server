package com.heymoa.diarization.application

import com.heymoa.diarization.application.exception.DiarizationNotMappedException
import com.heymoa.diarization.application.exception.NotNoteParticipantException
import com.heymoa.diarization.application.exception.ParticipantNotInNoteException
import com.heymoa.diarization.application.exception.SpeakerLabelNotFoundException
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.transcription.application.dto.NoteTranscript
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 화자에 참석자를 연결하거나 「참석자 아님」으로 확정한다 (APP-421).
 *
 * **응답이 화자 목록 전체다.** 한 명을 연결하면 **다른 화자에게서 그 사람이 떨어지므로**
 * 부분 응답으로는 화면이 안 맞는다.
 */
@Service
class AssignNoteSpeakerService(
    private val noteAccessHandler: NoteAccessHandler,
    private val participantRepository: NoteParticipantRepository,
    private val assignmentRepository: SpeakerAssignmentRepository,
    private val diarizationView: DiarizationViewHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(
        userId: String,
        noteId: String,
        label: String,
        targetUserId: String?,
    ): NoteTranscript.Diarization {
        noteAccessHandler.requireNoteMember(userId, noteId)
        // **참석자만 쓴다.** 회의에 없던 사람은 대표 발화를 봐도 짐작할 근거가 없고,
        // 그런 사람이 이름을 달면 회의록이 조용히 틀린다
        participantRepository.findByNoteIdAndUserId(noteId, userId)
            ?: throw NotNoteParticipantException()

        val diarization = diarizationView.of(noteId)
        if (diarization.status != NoteTranscript.Diarization.Status.MAPPED) {
            throw DiarizationNotMappedException()
        }
        if (diarization.speakers.none { it.label == label }) throw SpeakerLabelNotFoundException()

        // 계약은 userId 로 받지만 저장은 참여 기록 id 로 한다 — 연결의 대상은 계정이 아니라
        // **이 회의의 참여 기록**이다. 나중에 계정 없는 외부 참석자를 열 때 여기가 안 바뀐다
        val participantId = targetUserId?.let {
            participantRepository.findByNoteIdAndUserId(noteId, it)?.id
                ?: throw ParticipantNotInNoteException()
        }

        // **한 사람이 두 화자일 수 없다.** 새로 붙이기 전에 이전 자리에서 뗀다
        participantId?.let { id ->
            assignmentRepository.findByNoteIdAndParticipantId(noteId, id)
                ?.takeIf { it.speakerLabel != label }
                ?.detach(userId)
        }

        val existing = assignmentRepository.findByNoteIdAndSpeakerLabel(noteId, label)
        if (existing != null) {
            existing.assignTo(participantId, userId)
        } else {
            assignmentRepository.save(SpeakerAssignment.create(noteId, label, participantId, userId))
        }

        log.info(
            "화자를 연결했습니다: noteId={}, label={}, targetUserId={}, editedBy={}",
            noteId,
            label,
            targetUserId,
            userId,
        )
        return diarizationView.of(noteId)
    }
}
