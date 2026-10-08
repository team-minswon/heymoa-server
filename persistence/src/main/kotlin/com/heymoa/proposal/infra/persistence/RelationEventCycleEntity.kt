package com.heymoa.proposal.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.proposal.domain.RelationEventCycle
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.io.Serializable

/** 판정 바퀴 응답의 JPA 매핑이다. 한 번 넣으면 바뀌지 않는다. */
@Entity
@Table(name = "relation_event_cycles")
class RelationEventCycleEntity(
    @EmbeddedId
    val id: Key,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false, updatable = false)
    val results: String,
) : AuditableJpaEntity() {
    @Embeddable
    data class Key(
        @Column(name = "note_id", length = 13, nullable = false)
        val noteId: String,
        @Column(name = "cycle_key", length = 13, nullable = false)
        val cycleKey: String,
    ) : Serializable

    fun toDomain(): RelationEventCycle = RelationEventCycle(RelationEventCycle.Id(id.noteId, id.cycleKey), results)

    companion object {
        fun from(cycle: RelationEventCycle): RelationEventCycleEntity =
            RelationEventCycleEntity(Key(cycle.id.noteId, cycle.id.cycleKey), cycle.results)
    }
}
