package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.domain.ContextClassificationRun

interface ContextClassificationRunRepository {
    fun insertInProgress(noteId: String, runKey: String, payloadHash: String)

    fun findByRunKey(runKey: String): ContextClassificationRun?

    fun findByRunKeyForUpdate(runKey: String): ContextClassificationRun?

    fun count(): Long
}
