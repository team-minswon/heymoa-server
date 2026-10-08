package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.RelationEventRepository
import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationEventCycle
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class RelationEventRepositoryImpl(
    private val events: RelationEventJpaRepository,
    private val cycles: RelationEventCycleJpaRepository,
) : RelationEventRepository {
    /** IDENTITY 라 id 는 INSERT 때 채워진다. 반환값이 id 를 가진 모델이다. */
    override fun saveAll(events: List<RelationEvent>): List<RelationEvent> =
        this.events.saveAll(events.map(RelationEventEntity::from)).map { it.toDomain() }

    override fun lastSequence(noteId: String): Long = events.lastSequence(noteId)

    override fun findCycle(noteId: String, cycleKey: String): RelationEventCycle? =
        cycles.findByIdOrNull(RelationEventCycleEntity.Key(noteId, cycleKey))?.toDomain()

    override fun saveCycle(cycle: RelationEventCycle) {
        cycles.save(RelationEventCycleEntity.from(cycle))
    }
}
