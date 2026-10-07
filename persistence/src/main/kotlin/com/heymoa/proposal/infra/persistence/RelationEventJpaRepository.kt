package com.heymoa.proposal.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface RelationEventJpaRepository : JpaRepository<RelationEventEntity, Long> {
    @Query("select coalesce(max(e.sequence), 0) from RelationEventEntity e where e.noteId = :noteId")
    fun lastSequence(noteId: String): Long
}
