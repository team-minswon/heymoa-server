package com.heymoa.note.application

fun interface NoteDeletionCleanup {
    fun deleteReferences(noteId: String, projectId: String, requestedBy: String)
}
