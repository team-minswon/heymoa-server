package com.heymoa.outbox.application

/** 아웃박스 행이 저장됐다. 커밋된 뒤에만 [OutboxCommitKick] 이 받는다. */
data class OutboxEventSaved(val id: Long)
