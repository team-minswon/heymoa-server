package com.heymoa.shared.application

interface AudioObjectStore {
    val enabled: Boolean

    /** 이미 있으면 안 덮습니다(`If-None-Match: *` → 412). [PutOutcome.CONFLICT] 는 정상 흐름에 없는 버그 신호입니다. */
    fun put(key: String, audio: ByteArray, checksum: String, metadata: Map<String, String> = emptyMap()): PutOutcome

    fun list(prefix: String): List<Listed>

    fun metadata(key: String): Map<String, String>?

    /** 한 번에 [MAX_DELETE_BATCH] 개까지입니다. 없는 키는 성공이고, 하나라도 실패하면 던집니다. */
    fun delete(keys: List<String>)

    data class Listed(val key: String, val bytes: Long)

    companion object {
        const val CHECKSUM_METADATA_KEY = "sha256"

        /** S3 `DeleteObjects` 한 번의 상한. */
        const val MAX_DELETE_BATCH = 1_000
    }

    enum class PutOutcome {
        STORED,

        ALREADY_STORED,

        CONFLICT,
    }
}
