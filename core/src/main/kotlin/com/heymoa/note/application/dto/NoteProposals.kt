package com.heymoa.note.application.dto

/** 노트의 명제 id 전부와 그중 철회된 것입니다. 안건 소속을 검사하고, 읽을 때 철회된 명제를 빼는 데 씁니다. */
data class NoteProposals(val all: Set<String>, val retracted: Set<String>)
