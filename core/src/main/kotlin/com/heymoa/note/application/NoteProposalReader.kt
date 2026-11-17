package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteProposals

fun interface NoteProposalReader {
    fun read(noteId: String): NoteProposals
}
