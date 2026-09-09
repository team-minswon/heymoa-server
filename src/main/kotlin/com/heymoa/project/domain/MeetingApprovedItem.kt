package com.heymoa.project.domain

import jakarta.persistence.AttributeOverride
import jakarta.persistence.AttributeOverrides
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.Embedded

@Embeddable
data class MeetingApprovedItem(
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "itemId", column = Column(name = "review_item_id", length = 13, nullable = false)),
        AttributeOverride(name = "revision", column = Column(name = "review_item_revision", nullable = false)),
    )
    val review: KnowledgeReference,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "itemId", column = Column(name = "item_id", length = 13, nullable = false)),
        AttributeOverride(name = "revision", column = Column(name = "item_revision", nullable = false)),
    )
    val approved: KnowledgeReference,
)
