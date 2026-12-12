CREATE TABLE bootstrap_seed (
  seed_key VARCHAR(64) NOT NULL,
  event_id BIGINT,
  PRIMARY KEY (seed_key),
  CONSTRAINT fk_bootstrap_event FOREIGN KEY (event_id) REFERENCES activity_event(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
