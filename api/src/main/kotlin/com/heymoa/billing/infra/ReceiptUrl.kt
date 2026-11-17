package com.heymoa.billing.infra

internal fun receiptUrlOrNull(raw: String?): String? =
    raw?.takeIf { it.startsWith("https://") && it.length <= MAX_RECEIPT_URL_LENGTH }

private const val MAX_RECEIPT_URL_LENGTH = 200
