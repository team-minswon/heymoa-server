package com.heymoa.note.application

/**
 * 회의록 공유 메일의 PDF 를 내구 저장소에 둡니다. 구현은 api 의 `S3NoteShareMailPdfStore` 입니다. 접수가 올리고 발송 소비자가
 * 읽습니다 — 큐 봉투에는 파일을 싣지 않습니다(claim-check).
 */
interface NoteShareMailPdfStore {
    fun put(key: String, content: ByteArray)

    /** 없는 키면 null 입니다. 수명 주기(30일)가 지운 뒤 DLQ 를 다시 흘리면 그렇습니다. */
    fun get(key: String): ByteArray?

    /** 없는 키도 성공입니다. 실패는 호출자가 재시도합니다. */
    fun delete(key: String)
}
