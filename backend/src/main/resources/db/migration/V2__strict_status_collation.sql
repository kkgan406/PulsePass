-- utf8mb4_bin uses PAD SPACE; NO PAD prevents trailing spaces matching valid states.
ALTER TABLE activities MODIFY status VARCHAR(16) COLLATE utf8mb4_0900_as_cs NOT NULL;
ALTER TABLE ticket_types MODIFY status VARCHAR(16) COLLATE utf8mb4_0900_as_cs NOT NULL;
ALTER TABLE orders MODIFY status VARCHAR(16) COLLATE utf8mb4_0900_as_cs NOT NULL;
