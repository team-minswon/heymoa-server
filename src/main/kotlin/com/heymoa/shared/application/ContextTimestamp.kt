package com.heymoa.shared.application

import java.time.Instant
import java.time.format.DateTimeFormatterBuilder

private val CONTEXT_TIMESTAMP_FORMAT = DateTimeFormatterBuilder().appendInstant(3).toFormatter()

fun formatContextTimestamp(instant: Instant): String = CONTEXT_TIMESTAMP_FORMAT.format(instant)
