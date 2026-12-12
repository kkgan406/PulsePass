CREATE TABLE idempotency_request (
  user_id BIGINT NOT NULL,
  operation VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  ticket_type_id BIGINT NOT NULL,
  created_at DATETIME(6) NOT NULL DEFAULT (UTC_TIMESTAMP(6)),
  PRIMARY KEY (user_id, operation, request_key),
  CONSTRAINT fk_idempotency_user FOREIGN KEY (user_id) REFERENCES app_user(id),
  CONSTRAINT ck_idempotency_operation CHECK (operation = 'PURCHASE'),
  CONSTRAINT ck_idempotency_key CHECK (CHAR_LENGTH(request_key) BETWEEN 1 AND 128),
  CONSTRAINT ck_idempotency_ticket CHECK (ticket_type_id > 0)
) ENGINE=InnoDB;
