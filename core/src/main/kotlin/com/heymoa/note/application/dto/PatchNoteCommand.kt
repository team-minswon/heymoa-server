package com.heymoa.note.application.dto

import com.heymoa.shared.application.FieldPatch

data class PatchNoteCommand(val userId: String, val noteId: String, val title: FieldPatch<String>)
