CREATE TABLE purchase_order (
  order_id VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  user_id BIGINT NOT NULL,
  ticket_type_id BIGINT NOT NULL,
  amount_cent BIGINT NOT NULL,
  status VARCHAR(16) NOT NULL,
  created_at DATETIME(6) NOT NULL,
  cancelled_at DATETIME(6) NULL,
  active_marker TINYINT GENERATED ALWAYS AS (CASE WHEN status = 'CONFIRMED' THEN 1 ELSE NULL END) STORED,
  PRIMARY KEY (order_id),
  CONSTRAINT fk_order_user FOREIGN KEY (user_id) REFERENCES app_user(id),
  CONSTRAINT fk_order_ticket FOREIGN KEY (ticket_type_id) REFERENCES ticket_type(id),
  CONSTRAINT uk_order_active UNIQUE (user_id, ticket_type_id, active_marker),
  CONSTRAINT ck_order_amount CHECK (amount_cent >= 0),
  CONSTRAINT ck_order_status CHECK (status IN ('CONFIRMED', 'CANCELLED')),
  CONSTRAINT ck_order_cancellation CHECK (
    (status = 'CONFIRMED' AND cancelled_at IS NULL) OR
    (status = 'CANCELLED' AND cancelled_at IS NOT NULL AND cancelled_at >= created_at)),
  INDEX ix_order_user_created (user_id, created_at, order_id),
  INDEX ix_order_ticket_status (ticket_type_id, status)
) ENGINE=InnoDB;

ALTER TABLE idempotency_request
  ADD COLUMN state VARCHAR(16) NOT NULL DEFAULT 'BOUND',
  ADD COLUMN success_order_id VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NULL,
  ADD COLUMN success_body JSON NULL,
  ADD CONSTRAINT fk_idempotency_order FOREIGN KEY (success_order_id) REFERENCES purchase_order(order_id),
  ADD CONSTRAINT ck_idempotency_state CHECK (
    (state = 'BOUND' AND success_order_id IS NULL AND success_body IS NULL) OR
    (state = 'SUCCEEDED' AND success_order_id IS NOT NULL AND success_body IS NOT NULL));
