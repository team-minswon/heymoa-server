package com.heymoa.transcription.application.dto

/** 두 스트림 겹치기(APP-728)에서 옛 스트림이 자른 자리(회의 축)와 그때까지 낸 끝 글자. */
data class HandoverCut(val cutMs: Long, val tail: String)
