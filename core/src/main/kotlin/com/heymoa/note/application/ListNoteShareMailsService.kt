package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteShareMailResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 한 노트에서 내가 보낸 공유 메일과 받는 사람별 결과를 최근 것부터 돌려줍니다. 보내기 창을 닫아 메일 id 를 잃어도 결과를 다시
 * 볼 수 있게 합니다. 다른 사람이 보낸 메일은 주소가 담겨 있어 넣지 않습니다. 최근 [LIMIT] 통까지입니다.
 */
@Service
class ListNoteShareMailsService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteShareMailRepository: NoteShareMailRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): List<NoteShareMailResult> {
        noteAccessHandler.requireNoteMember(userId, noteId)
        val mails = noteShareMailRepository.findLatestByNoteAndRequester(noteId, userId, LIMIT)
        val recipients = noteShareMailRepository.findRecipients(mails.mapNotNull { it.id }).groupBy { it.mailId }
        return mails.map { NoteShareMailResult.of(it, recipients[it.id].orEmpty()) }
    }

    companion object {
        const val LIMIT = 20
    }
}
