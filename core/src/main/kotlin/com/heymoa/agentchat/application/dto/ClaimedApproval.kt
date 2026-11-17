package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.NoteState
import com.heymoa.agentchat.domain.ScopeRef
import java.time.Instant

data class ClaimedApproval(
    val turnId: String,
    val workspaceId: String,
    val message: String,
    val scope: List<ScopeRef>,
    val noteStates: List<NoteState>? = null,
    val requestedAt: Instant? = null,
)
