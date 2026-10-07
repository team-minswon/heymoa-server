package com.heymoa.diarization.application

/**
 * 합본이 기대한 크기가 아니다 (APP-419).
 *
 * **제출하기 전에 멈추려고 있는 예외다.** 짧은 합본을 정상으로 보내면 뒤의 turn 좌표가
 * 통째로 밀리는데, 값이 있고 그럴듯해서 아무도 못 알아챈다.
 */
class MergedAudioSizeMismatchException(message: String) : RuntimeException(message)
