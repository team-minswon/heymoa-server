package com.realillust.apikey.application.dto

import java.time.Instant

data class ApiKeyCreateResult(
    val id: String,
    val name: String,
    val secretKey: String,
    val maskedKey: String,
    val status: String,
    val createdAt: Instant,
)
