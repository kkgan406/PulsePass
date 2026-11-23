CREATE TABLE users (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

CREATE TABLE activities (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    name VARCHAR(128) NOT NULL,
    starts_at DATETIME(3) NOT NULL,
    sale_starts_at DATETIME(3) NOT NULL,
    sale_ends_at DATETIME(3) NOT NULL,
    status VARCHAR(16) COLLATE utf8mb4_bin NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT ck_activity_sale_window CHECK (sale_starts_at < sale_ends_at),
    CONSTRAINT ck_activity_status CHECK (status IN ('DRAFT', 'ON_SALE', 'CLOSED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

CREATE TABLE ticket_types (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    activity_id BIGINT UNSIGNED NOT NULL,
    name VARCHAR(64) NOT NULL,
    price DECIMAL(10,2) NOT NULL,
    status VARCHAR(16) COLLATE utf8mb4_bin NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_ticket_activity_id (activity_id, id),
    UNIQUE KEY uq_ticket_activity_name (activity_id, name),
    CONSTRAINT fk_ticket_activity FOREIGN KEY (activity_id) REFERENCES activities(id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT ck_ticket_price CHECK (price >= 0),
    CONSTRAINT ck_ticket_status CHECK (status IN ('ON_SALE', 'CLOSED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

CREATE TABLE inventories (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    ticket_type_id BIGINT UNSIGNED NOT NULL,
    total INT NOT NULL,
    available INT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_inventory_ticket (ticket_type_id),
    CONSTRAINT fk_inventory_ticket FOREIGN KEY (ticket_type_id) REFERENCES ticket_types(id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT ck_inventory_total CHECK (total >= 0),
    CONSTRAINT ck_inventory_available CHECK (available >= 0 AND available <= total)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

CREATE TABLE orders (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id BIGINT UNSIGNED NOT NULL,
    activity_id BIGINT UNSIGNED NOT NULL,
    ticket_type_id BIGINT UNSIGNED NOT NULL,
    price_snapshot DECIMAL(10,2) NOT NULL,
    status VARCHAR(16) COLLATE utf8mb4_bin NOT NULL,
    active_order_marker TINYINT GENERATED ALWAYS AS (CASE WHEN status = 'CONFIRMED' THEN 1 ELSE NULL END) STORED,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_order_active (user_id, activity_id, active_order_marker),
    KEY idx_order_activity_ticket (activity_id, ticket_type_id),
    KEY idx_order_user_created (user_id, created_at),
    CONSTRAINT fk_order_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_order_activity FOREIGN KEY (activity_id) REFERENCES activities(id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_order_ticket_activity FOREIGN KEY (activity_id, ticket_type_id) REFERENCES ticket_types(activity_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT ck_order_price CHECK (price_snapshot >= 0),
    CONSTRAINT ck_order_status CHECK (status IN ('CONFIRMED', 'CANCELLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
