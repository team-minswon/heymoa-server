package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteParticipantInfo
import com.heymoa.note.application.dto.ReplaceNoteParticipantsCommand
import com.heymoa.note.application.exception.NotWorkspaceMemberException
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.workspace.application.WorkspaceMemberQueryDao
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 참여자를 통째로 갈아끼운다. web의 선택 UI가 체크박스 목록이라 늘 최종 상태를 알고 있어서,
 * add/remove를 따로 두지 않고 전체 교체 하나로 받는다.
 *
 * **회의 상태로 막지 않는다.** 참여자는 라이프사이클이 아니라 메타데이터이고 수정이 되돌릴 수
 * 있어서, IN_PROGRESS든 ENDED든 언제나 편집할 수 있다. 삭제(APP-335)가 IN_PROGRESS를 막은 것과
 * 다른 판단이다.
 */
@Service
class ReplaceNoteParticipantsService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val noteParticipantRepository: NoteParticipantRepository,
    private val workspaceMemberQueryDao: WorkspaceMemberQueryDao,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: ReplaceNoteParticipantsCommand): List<NoteParticipantInfo> {
        val project = noteAccessHandler.requireNoteProjectForUpdate(command.userId, command.noteId)
        val requested = command.participantUserIds.distinct()

        // ponytail: 워크스페이스 멤버를 통째로 읽어 메모리에서 검증한다. 워크스페이스 하나의
        // 멤버 수가 팀 규모라 지금은 이게 가장 싸다. 수천 명이 되면 IN 절 조회로 바꾼다.
        val memberIds = workspaceMemberQueryDao.findAllByWorkspaceId(project.workspaceId)
            .mapTo(mutableSetOf()) { it.userId }
        val notMembers = requested.filterNot { it in memberIds }
        if (notMembers.isNotEmpty()) throw NotWorkspaceMemberException("워크스페이스 멤버가 아닌 참여자: $notMembers")

        noteParticipantRepository.deleteAllByNoteId(command.noteId)
        noteParticipantRepository.saveAll(requested.map { NoteParticipant.of(command.noteId, it) })

        log.info(
            "노트 참여자 교체 완료: userId={}, noteId={}, participantCount={}",
            command.userId,
            command.noteId,
            requested.size,
        )
        return noteParticipantHandler.resolve(command.noteId)
    }
}
