package com.heymoa.transcription.application.dto

/**
 * 두 스트림 겹치기(APP-728)에서 옛 스트림이 자른 자리(회의 축)와 그때까지 낸 끝 글자. [atEnd] 면 옛 스트림의 발화 끝(`<end>`)에서
 * 잘랐다 — 아니면 발화 가운데서 잘랐을 수 있어 그 발화의 나머지는 새 스트림 몫이다.
 */
data class HandoverCut(val cutMs: Long, val tail: String, val atEnd: Boolean = false)
