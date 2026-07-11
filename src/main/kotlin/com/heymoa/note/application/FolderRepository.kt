package com.heymoa.note.application

import com.heymoa.note.domain.Folder

interface FolderRepository {
    fun findById(id: String): Folder?
}
