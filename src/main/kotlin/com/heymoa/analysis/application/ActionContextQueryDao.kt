package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.ActionContextSegment

interface ActionContextQueryDao {
    fun citations(noteId: String, ids: Set<String>, maxCharacters: Int): List<ActionContextSegment>
    fun surrounding(
        noteId: String,
        direct: List<ActionContextSegment>,
        distance: Int,
        limit: Int,
        maxCharacters: Int,
    ): List<ActionContextSegment>
}
