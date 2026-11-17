package com.heymoa.workspace.application.dto

data class GuestLinkResult(val changedNoteCount: Long, val changedNotes: List<GuestLinkNote>) {
    companion object {
        const val MAX_LISTED_NOTES = 100
    }
}

data class GuestLinkNote(val noteId: String, val title: String)
