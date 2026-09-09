package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.ActionContext
import com.heymoa.analysis.application.dto.ActionContextQuery
import com.heymoa.analysis.application.dto.ActionContextSegment
import com.heymoa.analysis.application.exception.ActionContextConflictException
import com.heymoa.analysis.application.exception.ActionContextLimitExceededException
import com.heymoa.analysis.application.exception.ActionContextSourceUnavailableException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.analysis.infra.ActionContextReadMetrics
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class ReadActionContextService(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val notes: NoteRepository,
    private val reviews: MeetingReviewRepository,
    private val dao: ActionContextQueryDao,
    private val metrics: ActionContextReadMetrics,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    operator fun invoke(query: ActionContextQuery): ActionContext {
        val started = System.nanoTime()
        var failure: String? = null
        var result: ActionContext? = null
        try {
            result = read(query)
            return result
        } catch (error: Exception) {
            failure = error.javaClass.simpleName
            throw error
        } finally {
            metrics.record(failure, System.nanoTime() - started, result?.segments?.size, result?.truncated)
        }
    }

    private fun read(query: ActionContextQuery): ActionContext {
        access.requireMember(query.workspaceId, query.requestedBy)
        projects.findByIdAndWorkspaceId(query.projectId, query.workspaceId) ?: throw ProjectNotFoundException()
        val note = notes.findById(query.noteId) ?: throw NoteNotFoundException()
        if (note.projectId != query.projectId) throw NoteNotFoundException()
        val review = reviews.findByNoteId(query.noteId) ?: throw MeetingReviewNotFoundException()
        val item = review.items.singleOrNull { it.itemId == query.itemId } ?: throw MeetingReviewNotFoundException()
        if (item.revision != query.revision || item.kind != ProposalKind.ACTION_ITEM || !item.included) {
            throw ActionContextConflictException()
        }
        val ids = item.citations.map { it.segmentId }.toSet()
        if (ids.isEmpty()) throw ActionContextConflictException()
        val itemCharacters = size(item.content) + size(item.assigneeText) + size(item.dueText)
        if (ids.size > query.maxSegments || itemCharacters > query.maxCharacters) {
            throw ActionContextLimitExceededException()
        }
        val direct = dao.citations(query.noteId, ids, query.maxCharacters)
        if (direct.map { it.segmentId }.toSet() != ids) throw ActionContextSourceUnavailableException()
        direct.forEach { checkSource(query.noteId, it) }
        var characters = itemCharacters + direct.sumOf { characters(it) }
        if (characters > query.maxCharacters) throw ActionContextLimitExceededException()
        val available = query.maxSegments - direct.size
        val surrounding = dao.surrounding(
            query.noteId,
            direct,
            query.surroundingSegments,
            available + 1,
            query.maxCharacters,
        )
        val selected = mutableListOf<ActionContextSegment>()
        for (segment in surrounding.take(available)) {
            checkSource(query.noteId, segment)
            val cost = characters(segment)
            if (characters + cost > query.maxCharacters) break
            selected.add(segment)
            characters += cost
        }
        return ActionContext(
            query.projectId,
            query.noteId,
            requireNotNull(review.id),
            review.revision,
            item,
            (direct + selected).sortedBy { it.sequence },
            selected.size < surrounding.size,
        )
    }

    private fun checkSource(noteId: String, segment: ActionContextSegment) {
        if (segment.participantId != null && (segment.participantNoteId != noteId || segment.name == null)) {
            throw ActionContextSourceUnavailableException()
        }
    }

    private fun characters(segment: ActionContextSegment) = size(segment.text) + (segment.name?.let(::size) ?: 0)
    private fun size(text: String?) = text?.codePointCount(0, text.length) ?: 0
}
