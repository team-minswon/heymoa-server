package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteProjection
import com.heymoa.note.application.dto.NoteResult
import java.time.Instant

data class NoteResponse(
    val noteId: String,
    val projectId: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    companion object {
        fun from(result: NoteResult): NoteResponse = NoteResponse(
            result.noteId,
            result.projectId,
            result.title,
            result.createdAt,
            result.updatedAt,
        )

        fun from(projection: NoteProjection): NoteResponse = NoteResponse(
            projection.noteId,
            projection.projectId,
            projection.title,
            projection.createdAt,
            projection.updatedAt,
        )
    }
}
