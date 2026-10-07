package com.heymoa.diarization.application

import java.nio.file.Path
import java.time.Duration

/**
 * 합본을 올리고 업체가 받아 갈 주소를 준다 (APP-419).
 *
 * 조각을 읽는 [MergedAudioSource] 와 가른다 — 저쪽은 스트림 하나면 되고 이쪽은 업로드와
 * 서명이 필요하다.
 */
interface MergedAudioStore {
    /** @return 올라간 S3 키. */
    fun upload(key: String, file: Path): String

    /**
     * 업체가 받아 갈 임시 주소.
     *
     * **유효 기간을 자격증명 수명보다 짧게 잡는다.** EC2 Role 의 임시 자격증명으로 서명하는데,
     * 그 자격증명이 만료되면 **서명한 URL 도 같이 죽는다.**
     */
    fun presignedGetUrl(key: String, ttl: Duration): String

    /** 없는 키도 성공이다. */
    fun delete(key: String)
}
