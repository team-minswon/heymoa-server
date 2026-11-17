package com.heymoa.support

import com.heymoa.note.application.NoteShareMailPdfStore
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.util.concurrent.ConcurrentHashMap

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
