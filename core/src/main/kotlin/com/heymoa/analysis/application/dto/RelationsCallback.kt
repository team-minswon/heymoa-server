package com.heymoa.analysis.application.dto

/** 노트에서 RELATIONS 를 가장 최근에 요청한 요청과 그 callback 원문. 아직 callback 이 없으면 [body] 가 null 입니다. */
data class RelationsCallback(val noteId: String, val requestId: String, val body: String?)
