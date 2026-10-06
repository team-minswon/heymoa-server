-- 회의 안 관계는 실시간 원장에서 오고 원장 사건에는 판정 이유가 없다. 값을 지어내지 않고 비워 저장하므로 필수를 푼다.
-- 이미 저장된 행의 값은 그대로다. 되돌리려면 null 행이 없을 때만 SET NOT NULL 을 다시 건다.
ALTER TABLE knowledge_relations
    ALTER COLUMN reason DROP NOT NULL;
