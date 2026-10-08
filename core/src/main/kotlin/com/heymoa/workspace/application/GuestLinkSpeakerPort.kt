package com.heymoa.workspace.application

/**
 * 임시 참여자 연동이 화자 지정을 옮기는 자리 (APP-967). 워크스페이스가 소유하고 `diarization` 이 구현한다.
 */
interface GuestLinkSpeakerPort {
    /**
     * 라벨 지정과 발화 단위 지정을 **둘 다** 옮기고 옮긴 행 수를 돌려준다. 벌크 UPDATE 라 이 줄에서 곧바로
     * DB 에 나가므로, 부르는 쪽의 삭제보다 먼저 부르면 순서가 뒤집힐 수 없다.
     */
    fun repointSpeakers(fromParticipantId: String, toParticipantId: String): Long
}
