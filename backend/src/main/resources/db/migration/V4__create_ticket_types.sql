CREATE TABLE ticket_type (
  id BIGINT NOT NULL AUTO_INCREMENT,
  event_id BIGINT NOT NULL,
  name VARCHAR(100) NOT NULL,
  price_cent BIGINT NOT NULL,
  total_stock INT NOT NULL,
  available_stock INT NOT NULL,
  PRIMARY KEY (id),
  KEY ix_ticket_event (event_id, id),
  CONSTRAINT fk_ticket_event FOREIGN KEY (event_id) REFERENCES activity_event(id),
  CONSTRAINT ck_ticket_price CHECK (price_cent >= 0),
  CONSTRAINT ck_ticket_total CHECK (total_stock > 0),
  CONSTRAINT ck_ticket_available CHECK (available_stock >= 0 AND available_stock <= total_stock)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
