package com.heymoa.project.domain

sealed interface ProjectSummaryCompletion {
    data class Succeeded(val resultVersion: String, val content: ProjectSummaryContent) : ProjectSummaryCompletion
    data class Failed(val code: String) : ProjectSummaryCompletion
}
