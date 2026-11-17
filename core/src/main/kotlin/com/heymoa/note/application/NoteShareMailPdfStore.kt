package com.heymoa.note.application

interface NoteShareMailPdfStore {
    fun put(key: String, content: ByteArray)

    /** 없는 키면 null 입니다(수명 주기 30일이 지운 뒤). */
    fun get(key: String): ByteArray?

    /** 없는 키도 성공입니다. */
    fun delete(key: String)
}
