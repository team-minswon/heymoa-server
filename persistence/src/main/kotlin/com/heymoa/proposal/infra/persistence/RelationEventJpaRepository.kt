package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.domain.RelationEvent
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface RelationEventJpaRepository : JpaRepository<RelationEvent, Long> {
    @Query("select coalesce(max(e.sequence), 0) from RelationEvent e where e.noteId = :noteId")
    fun lastSequence(noteId: String): Long
}
