package com.heymoa.proposal.application.dto

import com.heymoa.proposal.domain.RelationEventDraft

data class AppendRelationEventsCommand(val noteId: String, val cycleKey: String, val events: List<RelationEventDraft>)
