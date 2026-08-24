package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextClassificationSnapshotMaterial

interface ContextClassificationQueryDao {
    fun readSnapshot(
        noteId: String,
        afterSequence: Long,
        toSequence: Long,
        contextFromSequence: Long?,
    ): ContextClassificationSnapshotMaterial?
}
