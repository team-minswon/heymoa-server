package com.heymoa.project.infra.persistence

import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException

object ProjectAnalysisCaptureRace {
    private val insertKeys = setOf("pk_project_analysis_requests", "pk_project_concept_summaries")

    fun matches(error: DataIntegrityViolationException): Boolean = generateSequence<Throwable>(error) { it.cause }
        .filterIsInstance<ConstraintViolationException>()
        .any { it.constraintName in insertKeys }
}
