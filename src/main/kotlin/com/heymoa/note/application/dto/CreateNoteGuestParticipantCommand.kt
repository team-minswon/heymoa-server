package com.heymoa.note.application.dto

data class CreateNoteGuestParticipantCommand(val userId: String, val noteId: String, val displayName: String)
