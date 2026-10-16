package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteShareMailResult
import com.heymoa.note.application.exception.NoteShareMailNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 보낸 공유 메일 하나의 받는 사람별 발송 결과를 돌려줍니다. 받는 사람 주소는 보낸 사람이 직접 고른 것이라 **보낸 사람 본인만**
 * 봅니다 — 같은 노트의 다른 멤버에게는 없는 메일과 같게 404 입니다. 노트 열람 권한을 먼저 봐, 워크스페이스를 떠난 사람은 자기가
 * 보낸 메일도 못 봅니다.
 */
@Service
class GetNoteShareMailService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteShareMailRepository: NoteShareMailRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String, mailId: String): NoteShareMailResult {
        noteAccessHandler.requireNoteMember(userId, noteId)
        val mail = noteShareMailRepository.findById(mailId)
            ?.takeIf { it.noteId == noteId && it.requestedBy == userId }
            ?: throw NoteShareMailNotFoundException()
        return NoteShareMailResult.of(mail, noteShareMailRepository.findRecipients(mailId))
    }
}
