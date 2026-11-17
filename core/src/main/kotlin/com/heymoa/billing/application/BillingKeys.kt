package com.heymoa.billing.application

import java.util.UUID

fun newOrderId(): String = "hm" + UUID.randomUUID().toString().replace("-", "")

fun newIdempotencyKey(): String = UUID.randomUUID().toString()

private val PROVIDER_CODE = Regex("[A-Z0-9_]{1,64}")

fun sanitizeProviderCode(code: String?): String = code?.takeIf { PROVIDER_CODE.matches(it) } ?: "PROVIDER_ERROR"
