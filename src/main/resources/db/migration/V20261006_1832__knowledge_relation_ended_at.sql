-- 회의 원장에서 온 관계가 확정 뒤 원장에서 닫힌 시각입니다. 노드의 ended_at 과 같은 뜻이고, 관계는 이 값이 비어 있고 두 끝점이
-- 현재일 때 현재입니다. 기존 행은 모두 비어 있어 지금처럼 끝점으로만 현재성을 정합니다.
ALTER TABLE knowledge_relations
    ADD COLUMN ended_at TIMESTAMP(6) WITH TIME ZONE;
