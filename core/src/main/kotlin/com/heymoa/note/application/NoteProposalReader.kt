package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteProposals

/** 노트의 명제를 읽습니다. 노트가 명제보다 낮은 층이라 포트를 노트가 갖고 명제 쪽이 구현합니다. */
fun interface NoteProposalReader {
    fun read(noteId: String): NoteProposals
}
