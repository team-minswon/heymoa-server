package com.heymoa.support

import com.heymoa.note.application.NoteShareMailPdfStore
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.util.concurrent.ConcurrentHashMap

/**
 * 테스트 컨텍스트에는 버킷이 없어 S3 구현이 올리다 실패합니다. 공유 메일 접수·발송 검사가 PDF 를 주고받을 자리를 메모리에 둡니다.
 * S3 와의 왕복 자체는 이 검사들의 주제가 아닙니다.
 */
class InMemoryNoteShareMailPdfStore : NoteShareMailPdfStore {
    val objects = ConcurrentHashMap<String, ByteArray>()

    override fun put(key: String, content: ByteArray) {
        objects[key] = content
    }

    override fun get(key: String): ByteArray? = objects[key]

    override fun delete(key: String) {
        objects.remove(key)
    }
}

@TestConfiguration
class InMemoryNoteShareMailPdfStoreConfig {
    @Bean
    @Primary
    fun inMemoryNoteShareMailPdfStore(): InMemoryNoteShareMailPdfStore = InMemoryNoteShareMailPdfStore()
}
