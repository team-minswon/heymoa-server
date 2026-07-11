package com.heymoa.note.infra.persistence

import com.heymoa.note.domain.Folder
import org.springframework.data.jpa.repository.JpaRepository

interface FolderJpaRepository : JpaRepository<Folder, String>
