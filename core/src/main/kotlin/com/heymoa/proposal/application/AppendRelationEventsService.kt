package com.heymoa.proposal.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.proposal.application.dto.AppendRelationEventsCommand
import com.heymoa.proposal.application.dto.RelationAppendResult
import com.heymoa.proposal.domain.RelationAppendStatus
import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationEventCycle
import com.heymoa.proposal.domain.RelationEventDraft
import com.heymoa.proposal.domain.RelationEventRejectReason
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.event.RelationChangedEvent
import com.heymoa.shared.application.exception.ProjectNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.time.Clock

@Service
class AppendRelationEventsService(
    private val notes: NoteRepository,
    private val repository: RelationEventRepository,
    private val queryDao: RelationEventQueryDao,
    private val mapper: ObjectMapper,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    private val projects: ProjectReader,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: AppendRelationEventsCommand): List<RelationAppendResult> {
        val initial = notes.findById(command.noteId) ?: throw NoteNotFoundException()
        projects.findByIdForUpdate(initial.projectId) ?: throw ProjectNotFoundException()
        notes.findByIdForUpdate(command.noteId) ?: throw NoteNotFoundException()
        repository.findCycle(command.noteId, command.cycleKey)?.let { cycle ->
            log.info("관계 사건 바퀴 재전송 무시: noteId={}, cycleKey={}", command.noteId, command.cycleKey)
            return mapper.readValue(cycle.results)
        }

        val known = queryDao.findExistingRevisions(
            command.noteId,
            command.events.flatMap {
                listOf(it.source, it.target)
            },
        )
        var sequence = repository.lastSequence(command.noteId)
        val applied = mutableListOf<RelationEvent>()
        val results = command.events.map { draft ->
            rejection(draft, known)?.let { return@map RelationAppendResult.rejected(it) }
            val event = RelationEvent.create(command.noteId, ++sequence, command.cycleKey, draft)
            applied += event
            RelationAppendResult.applied(event.sequence)
        }
        repository.saveAll(applied)
        repository.saveCycle(
            RelationEventCycle(
                RelationEventCycle.Id(command.noteId, command.cycleKey),
                mapper.writeValueAsString(results),
            ),
        )
        publish(command.noteId, applied)
        log.info(
            "관계 사건 덧붙이기 완료: noteId={}, cycleKey={}, count={}, rejectedCount={}",
            command.noteId,
            command.cycleKey,
            applied.size,
            results.count { it.status == RelationAppendStatus.REJECTED },
        )
        return results
    }

    private fun rejection(draft: RelationEventDraft, known: Set<*>): RelationEventRejectReason? = when {
        draft.source.proposalId == draft.target.proposalId -> RelationEventRejectReason.SAME_PROPOSAL
        draft.source !in known || draft.target !in known -> RelationEventRejectReason.UNKNOWN_REVISION
        else -> null
    }

    private fun publish(noteId: String, applied: List<RelationEvent>) {
        val changes = applied.filter { it.type.opens != null }
            .associate { it.relationKey to checkNotNull(it.type.opens) }
            .map { (key, open) -> RelationChangedEvent.Change(key, open) }
        if (changes.isNotEmpty()) events.publishEvent(RelationChangedEvent(noteId, clock.instant(), changes))
    }
}
