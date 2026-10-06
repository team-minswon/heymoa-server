package com.heymoa.proposal.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.io.Serializable

/** 판정 바퀴 하나에 처음 돌려준 응답입니다. 같은 바퀴가 다시 오면 이것을 그대로 돌려줍니다. */
@Entity
@Table(name = "relation_event_cycles")
class RelationEventCycle(
    @EmbeddedId
    val id: Id,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false, updatable = false)
    val results: String,
) : AuditableEntity() {
    @Embeddable
    data class Id(
        @Column(name = "note_id", length = 13, nullable = false)
        val noteId: String,
        @Column(name = "cycle_key", length = 13, nullable = false)
        val cycleKey: String,
    ) : Serializable
}
