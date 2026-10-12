package com.heymoa.analysis.application.dto

/** 노트에서 RELATIONS 를 요청했고 callback 이 도착한 가장 최근 요청과 그 callback 원문입니다. */
data class RelationsCallback(val noteId: String, val requestId: String, val body: String)
