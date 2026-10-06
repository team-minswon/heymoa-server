package com.heymoa.proposal.application.dto

import com.heymoa.proposal.domain.RelationEvent

/** [nextSince] 가 있으면 다음 쪽이 있다. 그 값을 `since` 로 다시 부른다. */
data class RelationEventPage(val events: List<RelationEvent>, val nextSince: Long?)
