-- 기존 대화는 한국어를 유지합니다. 새 앱은 대화 생성 시 NULL을 명시하고 첫 메시지 때 언어를 확정합니다.
-- 앱을 되돌려도 이미 고정한 언어를 보존하도록 열을 남깁니다.
ALTER TABLE agent_chats ADD COLUMN language VARCHAR(2) DEFAULT 'ko' CHECK (language IN ('ko', 'en'));
