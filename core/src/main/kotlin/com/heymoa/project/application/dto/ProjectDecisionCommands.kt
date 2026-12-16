package com.heymoa.project.application.dto

data class CreateProjectDecisionCommand(
    val userId: String,
    val workspaceId: String,
    val projectId: String,
    val content: String,
)

data class ProjectDecisionRef(
    val userId: String,
    val workspaceId: String,
    val projectId: String,
    val decisionId: String,
    val expectedRevision: Long,
)

data class UpdateProjectDecisionCommand(val decision: ProjectDecisionRef, val content: String)

data class EndProjectDecisionCommand(val decision: ProjectDecisionRef, val reason: String)

data class SupersedeProjectDecisionCommand(val decision: ProjectDecisionRef, val content: String)
