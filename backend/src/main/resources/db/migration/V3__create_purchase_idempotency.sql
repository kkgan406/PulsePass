CREATE TABLE purchase_requests (
    user_id BIGINT UNSIGNED NOT NULL,
    request_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_status VARCHAR(16) COLLATE utf8mb4_0900_as_cs NOT NULL,
    order_id BIGINT UNSIGNED NULL,
    response_snapshot LONGTEXT NULL,
    error_status SMALLINT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (user_id, request_id),
    CONSTRAINT fk_purchase_request_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_purchase_request_order FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE RESTRICT,
    CONSTRAINT ck_purchase_request_status CHECK (request_status IN ('PROCESSING','SUCCEEDED','FAILED_FINAL')),
    CONSTRAINT ck_purchase_request_result CHECK (
      (request_status='PROCESSING' AND order_id IS NULL AND response_snapshot IS NULL AND error_status IS NULL) OR
      (request_status='SUCCEEDED' AND order_id IS NOT NULL AND response_snapshot IS NOT NULL AND error_status IS NULL) OR
      (request_status='FAILED_FINAL' AND order_id IS NULL AND response_snapshot IS NOT NULL AND error_status BETWEEN 400 AND 499)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
