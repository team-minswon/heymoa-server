package com.heymoa.analysis.application.dto

/** 발화의 화자 라벨과, 그 노트에서 사람이 라벨에 붙인 이름(없으면 null)입니다. */
data class SegmentSpeaker(val label: String, val name: String?)
