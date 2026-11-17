package com.heymoa.workspace.domain

import com.heymoa.shared.domain.TermText
import java.time.Instant

class WorkspaceTerm private constructor(
    val id: String?,
    val workspaceId: String,
    val term: String,
    val createdAt: Instant,
) {
    val key: String get() = TermText.key(term)

    companion object {
        const val MAX_COUNT = 200

        fun create(workspaceId: String, term: String): WorkspaceTerm =
            WorkspaceTerm(null, workspaceId, TermText.normalize(term), Instant.EPOCH)

        fun restore(id: String, workspaceId: String, term: String, createdAt: Instant): WorkspaceTerm =
            WorkspaceTerm(id, workspaceId, term, createdAt)
    }
}
