CREATE TABLE feedbacks
(
  id          VARCHAR(13)                 NOT NULL,
  user_id     VARCHAR(13)                 NOT NULL,
  kind        VARCHAR(20)                 NOT NULL,
  message     VARCHAR(1500)               NOT NULL,
  answer      VARCHAR(3000),
  answered_at TIMESTAMP(6) WITH TIME ZONE,
  created_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_feedbacks PRIMARY KEY (id),
  CONSTRAINT ck_feedbacks_kind CHECK (kind IN ('INCIDENT', 'QUESTION', 'SUGGESTION', 'OTHER')),
  CONSTRAINT ck_feedbacks_answer CHECK ((answer IS NULL) = (answered_at IS NULL)),
  CONSTRAINT fk_feedbacks_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE INDEX idx_feedbacks_user_id ON feedbacks (user_id, id DESC);
