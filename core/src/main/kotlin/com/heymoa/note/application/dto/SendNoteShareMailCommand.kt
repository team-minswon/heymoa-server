package com.heymoa.note.application.dto

import com.heymoa.note.domain.NoteShareMailInclude

class SendNoteShareMailCommand(
    val userId: String,
    val noteId: String,
    val file: ByteArray,
    val recipients: List<String>,
    val message: String?,
    val includes: Set<NoteShareMailInclude>,
)
