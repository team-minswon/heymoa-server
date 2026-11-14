package com.heymoa.billing.infra

/** PG 가 준 매출전표 주소가 `https://` 이고 200자 이하일 때만 돌려준다(APP-1600). 화면이 그대로 링크로 열어서 거른다. 로그에 싣지 않는다. */
internal fun receiptUrlOrNull(raw: String?): String? =
    raw?.takeIf { it.startsWith("https://") && it.length <= MAX_RECEIPT_URL_LENGTH }

private const val MAX_RECEIPT_URL_LENGTH = 200
