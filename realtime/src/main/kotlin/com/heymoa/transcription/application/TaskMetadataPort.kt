package com.heymoa.transcription.application

interface TaskMetadataPort {
    val taskId: String?

    fun isStopping(): Boolean

    fun isOutOfLoadBalancer(): Boolean
}
