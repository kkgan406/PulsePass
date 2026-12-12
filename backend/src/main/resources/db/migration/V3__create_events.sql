CREATE TABLE activity_event (
  id BIGINT NOT NULL AUTO_INCREMENT,
  name VARCHAR(200) NOT NULL,
  description VARCHAR(4000) NOT NULL,
  location VARCHAR(255) NOT NULL,
  event_starts_at DATETIME(6) NOT NULL,
  sale_starts_at DATETIME(6) NOT NULL,
  sale_ends_at DATETIME(6) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
  PRIMARY KEY (id),
  KEY ix_event_status_id (status, id),
  CONSTRAINT ck_event_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'CLOSED')),
  CONSTRAINT ck_event_sale_window CHECK (sale_starts_at < sale_ends_at),
  CONSTRAINT ck_event_time_order CHECK (sale_ends_at <= event_starts_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
