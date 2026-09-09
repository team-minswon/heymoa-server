package com.heymoa.project.domain

import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import io.hypersistence.tsid.TSID

sealed interface ProjectSummaryCompletion {
    data class Succeeded(val resultVersion: String, val content: ProjectSummaryContent) : ProjectSummaryCompletion {
        init {
            if (!TSID.isValid(resultVersion)) throw ProjectAnalysisResultInvalidException()
        }
    }
    data class Failed(val code: String) : ProjectSummaryCompletion {
        init {
            if (code.isBlank()) throw ProjectAnalysisResultInvalidException()
        }
    }
}
