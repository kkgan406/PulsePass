-- MySQL CHECK accepts UNKNOWN: require a non-null status code explicitly.
ALTER TABLE purchase_requests
  DROP CHECK ck_purchase_request_result,
  ADD CONSTRAINT ck_purchase_request_result CHECK (
      (request_status='PROCESSING' AND order_id IS NULL AND response_snapshot IS NULL AND error_status IS NULL) OR
      (request_status='SUCCEEDED' AND order_id IS NOT NULL AND response_snapshot IS NOT NULL AND error_status IS NULL) OR
      (request_status='FAILED_FINAL' AND order_id IS NULL AND response_snapshot IS NOT NULL AND error_status IS NOT NULL AND error_status BETWEEN 400 AND 499)
  );
