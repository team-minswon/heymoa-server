package com.heymoa.analysis.application.dto

data class MeetingTopicRelation(
    val sourceProposalId: String,
    val targetProposalId: String,
    val kind: String,
    val label: String,
)
