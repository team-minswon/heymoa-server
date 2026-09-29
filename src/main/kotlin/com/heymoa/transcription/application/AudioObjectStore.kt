package com.heymoa.transcription.application

/**
 * 소리를 내구 저장소에 올린다. S3 를 이 인터페이스 뒤에 둔다 — 적재를 끈 환경에서는
 * 아무것도 안 하는 구현이 들어가고, 도메인은 어느 쪽인지 모른다.
 */
interface AudioObjectStore {
    /** 적재를 하는 환경인가. 꺼져 있으면 버퍼도 안 돌린다 — 안 쓸 바이트를 힙에 들고 있을 이유가 없다. */
    val enabled: Boolean

    /**
     * 이미 있으면 안 덮는다 (`If-None-Match: *` → 412).
     * https://docs.aws.amazon.com/AmazonS3/latest/userguide/conditional-writes.html
     *
     * 재시도가 남의 것을 뭉개지 않게 하는 장치다.
     *
     * 세션당 이 키를 쓰는 사람은 하나뿐이라 [PutOutcome.CONFLICT] 는 정상 흐름에 없다.
     * 재시도가 아닌 충돌이 나오면 그것은 버그 신호다.
     */
    fun put(key: String, audio: ByteArray, checksum: String, metadata: Map<String, String> = emptyMap()): PutOutcome

    /** [prefix] 아래 오브젝트 전부. */
    fun list(prefix: String): List<Listed>

    /** 올릴 때 실은 메타데이터([CHECKSUM_METADATA_KEY] 포함). 없는 키면 null. */
    fun metadata(key: String): Map<String, String>?

    /** [keys] 를 지운다. 한 번에 [MAX_DELETE_BATCH] 개까지다. 없는 키는 성공이다. 하나라도 실패하면 던진다. */
    fun delete(keys: List<String>)

    data class Listed(val key: String, val bytes: Long)

    companion object {
        const val CHECKSUM_METADATA_KEY = "sha256"

        /** S3 `DeleteObjects` 한 번의 상한. */
        const val MAX_DELETE_BATCH = 1_000
    }

    enum class PutOutcome {
        /** 새로 올렸다. */
        STORED,

        /** 이미 있고 내용이 같다 — 우리가 이미 쓴 것이다. 재시도였다. */
        ALREADY_STORED,

        /** 이미 있는데 내용이 다르다. 같은 키를 둘이 쓰고 있다는 뜻이다. */
        CONFLICT,
    }
}
