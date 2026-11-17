package com.heymoa.note.application

interface NoteDeletionReconnectionPort {
    fun capture(noteId: String, projectId: String, requestedBy: String)
}
