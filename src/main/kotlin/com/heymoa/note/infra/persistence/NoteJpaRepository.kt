package com.heymoa.note.infra.persistence

import com.heymoa.note.domain.Note
import org.springframework.data.jpa.repository.JpaRepository

interface NoteJpaRepository : JpaRepository<Note, String>
