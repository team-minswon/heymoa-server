-- 회의 안 관계는 실시간 원장에서 오고, 원장 사건에는 판정 이유가 없습니다. 값을 지어내지 않고 비워서 저장하므로 필수를 풉니다.
-- 이미 저장된 행의 값은 그대로입니다. 되돌리려면 null 인 행이 없을 때만 SET NOT NULL 을 다시 걸 수 있습니다.
ALTER TABLE knowledge_relations
    ALTER COLUMN reason DROP NOT NULL;
