package com.heymoa.analysis.domain

/** 할 일 담당의 종류. 사람은 계정(USER)이거나 워크스페이스 임시 참여자(GUEST)이고, 회의 라벨은 화자 분리 라벨이다. */
enum class AssigneeType { USER, GUEST, SPEAKER_LABEL }
