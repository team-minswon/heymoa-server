package com.heymoa.project.application.event

/** 개념 요약의 근거(프로젝트 설명·승인 지식)가 바뀌었다. 커밋 뒤 개념 요약을 다시 요청하는 계기다. */
data class ProjectKnowledgeChangedEvent(val projectId: String, val requestedBy: String)
