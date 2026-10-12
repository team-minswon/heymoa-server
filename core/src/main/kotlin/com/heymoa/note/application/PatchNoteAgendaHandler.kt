package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteAgendaResult
import com.heymoa.note.application.dto.PatchNoteAgendaCommand
import com.heymoa.note.application.exception.NoteAgendaNotFoundException
import com.heymoa.note.domain.NoteAgenda
import com.heymoa.shared.application.Patched
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/** 안건 수정의 공유 자리입니다. 사람의 수정([UpdateNoteAgendaService])과 에이전트의 수정([invoke])이 같은 잠금과 저장을 지납니다. */
@Component
class PatchNoteAgendaHandler(private val edit: NoteAgendaEditHandler, private val agendas: NoteAgendaRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 노트를 잠근 채 지금 내용을 카드에 보인 내용과 비교하고 바꿉니다. 그사이 사람이 바꿨으면 `content` 가 `overwritten` 에
     * 실립니다. 회의가 끝났으면 공개 경로와 같이 거절합니다.
     */
    @Transactional
    operator fun invoke(command: PatchNoteAgendaCommand): Patched<NoteAgendaResult> {
        val agenda = lock(command.userId, command.noteId, command.agendaId)
        val overwritten = listOfNotNull(command.content.overwritten(agenda.content))
        return Patched(revise(command.userId, agenda, command.content.value), overwritten)
    }

    /** 노트 행을 잠그고 회의가 끝나지 않았는지 본 뒤 안건을 읽습니다. */
    fun lock(userId: String, noteId: String, agendaId: String): NoteAgenda {
        edit.lockEditable(userId, noteId)
        return agendas.findByNoteIdAndId(noteId, agendaId) ?: throw NoteAgendaNotFoundException()
    }

    /** 잠근 안건의 내용을 바꾸고 저장합니다. */
    fun revise(userId: String, agenda: NoteAgenda, content: String): NoteAgendaResult {
        agenda.edit(content)
        val saved = agendas.save(agenda)
        edit.changed(saved.noteId)
        log.info("사전 안건 수정 완료: userId={}, noteId={}, agendaId={}", userId, saved.noteId, saved.id)
        return NoteAgendaResult.from(saved)
    }
}
