package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectDecisionDetail
import com.heymoa.project.application.dto.ProjectDecisionLink
import com.heymoa.project.application.dto.ProjectDecisionNote
import com.heymoa.project.application.dto.ProjectDecisionPage
import com.heymoa.project.application.dto.ProjectDecisionResult
import com.heymoa.project.application.dto.ProjectDecisionRevisionResult
import com.heymoa.shared.domain.ProposalKind
import java.time.Instant

data class ProjectDecisionNoteResponse(val noteId: String, val title: String?) {
    companion object {
        fun from(note: ProjectDecisionNote) = ProjectDecisionNoteResponse(note.noteId, note.title)
    }
}

data class ProjectDecisionLinkResponse(val decisionId: String, val content: String) {
    companion object {
        fun from(link: ProjectDecisionLink) = ProjectDecisionLinkResponse(link.decisionId, link.content)
    }
}

data class ProjectDecisionEndResponse(
    val endedAt: Instant,
    val endedBy: String?,
    val reason: String?,
    val note: ProjectDecisionNoteResponse?,
    val supersededBy: ProjectDecisionLinkResponse?,
)

data class ProjectDecisionResponse(
    val decisionId: String,
    val revision: Long,
    val content: String,
    val current: Boolean,
    val edited: Boolean,
    val createdBy: String?,
    val decidedAt: Instant,
    val note: ProjectDecisionNoteResponse?,
    val end: ProjectDecisionEndResponse?,
) {
    companion object {
        fun from(result: ProjectDecisionResult) = ProjectDecisionResponse(
            result.decisionId,
            result.revision,
            result.content,
            result.current,
            result.edited,
            result.createdBy,
            result.decidedAt,
            result.note?.let(ProjectDecisionNoteResponse::from),
            result.end?.let { end ->
                ProjectDecisionEndResponse(
                    end.endedAt,
                    end.endedBy,
                    end.reason,
                    end.note?.let(ProjectDecisionNoteResponse::from),
                    end.supersededBy?.let(ProjectDecisionLinkResponse::from),
                )
            },
        )
    }
}

data class ProjectDecisionListResponse(
    val decisions: List<ProjectDecisionResponse>,
    val hasMore: Boolean,
    val nextId: String?,
) {
    companion object {
        fun from(page: ProjectDecisionPage) =
            ProjectDecisionListResponse(page.decisions.map(ProjectDecisionResponse::from), page.hasMore, page.nextId)
    }
}

data class ProjectDecisionDetailResponse(
    val decision: ProjectDecisionResponse,
    val supersedes: List<ProjectDecisionLinkResponse>,
    val relations: List<RelationResponse>,
    val evidence: List<EvidenceResponse>,
) {
    data class RelationResponse(
        val relationId: String,
        val kind: String,
        val label: String,
        val reason: String?,
        val current: Boolean,
        val outgoing: Boolean,
        val itemId: String,
        val itemKind: ProposalKind,
        val itemContent: String,
    )

    data class EvidenceResponse(val segmentId: String, val noteId: String, val text: String, val atMs: Long?)

    companion object {
        fun from(detail: ProjectDecisionDetail) = ProjectDecisionDetailResponse(
            ProjectDecisionResponse.from(detail.decision),
            detail.supersedes.map(ProjectDecisionLinkResponse::from),
            detail.relations.map {
                RelationResponse(
                    it.relationId,
                    it.kind,
                    it.label,
                    it.reason,
                    it.current,
                    it.outgoing,
                    it.itemId,
                    it.itemKind,
                    it.itemContent,
                )
            },
            detail.evidence.map { EvidenceResponse(it.segmentId, it.noteId, it.text, it.atMs) },
        )
    }
}

data class ProjectDecisionRevisionListResponse(val revisions: List<RevisionResponse>) {
    data class RevisionResponse(
        val revision: Long,
        val content: String,
        val changedBy: String?,
        val changedAt: Instant,
    )

    companion object {
        fun from(revisions: List<ProjectDecisionRevisionResult>) = ProjectDecisionRevisionListResponse(
            revisions.map { RevisionResponse(it.revision, it.content, it.changedBy, it.changedAt) },
        )
    }
}
