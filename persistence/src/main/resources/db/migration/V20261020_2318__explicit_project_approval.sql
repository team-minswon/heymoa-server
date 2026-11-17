ALTER TABLE meeting_review_items ADD COLUMN project_selected BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE meeting_review_items AS item
SET project_selected = item.included
FROM meeting_reviews AS review
WHERE item.review_id = review.id AND review.approval_id IS NOT NULL;
