-- 원본 included와 승인 기록은 유지합니다. 롤백 시 새 열을 유지하고 이전 코드를 사용할 수 있습니다.
ALTER TABLE meeting_review_items ADD COLUMN project_selected BOOLEAN NOT NULL DEFAULT FALSE;

-- 이미 확정된 항목의 기존 승계를 보존합니다. 미확정 검토는 명시적 선택을 새로 받습니다.
UPDATE meeting_review_items AS item
SET project_selected = item.included
FROM meeting_reviews AS review
WHERE item.review_id = review.id AND review.approval_id IS NOT NULL;
