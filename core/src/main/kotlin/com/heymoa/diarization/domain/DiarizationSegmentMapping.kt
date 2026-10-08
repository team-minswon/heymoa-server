package com.heymoa.diarization.domain

/** 실제 검사한 전사와 그 실행이 찾은 라벨입니다. 미확인 결과도 대상에서 빠뜨리지 않습니다. JPA 매핑은 영속 모듈의 임베디드가 갖습니다(APP-948). */
data class DiarizationSegmentMapping(val segmentId: String, val speakerLabel: String?)
