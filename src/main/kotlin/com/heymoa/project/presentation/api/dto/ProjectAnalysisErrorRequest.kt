package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException

data class ProjectAnalysisErrorRequest(val code: String, val message: String) {
    init {
        if (code.isBlank() || message.isBlank()) throw ProjectAnalysisResultInvalidException()
    }
}
