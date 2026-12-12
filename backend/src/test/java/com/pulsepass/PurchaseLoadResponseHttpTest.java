package com.pulsepass;

import static com.pulsepass.support.PurchaseLoadResponse.Kind.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.pulsepass.support.PurchaseLoadResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PurchaseLoadResponseHttpTest extends OrderHttpTestSupport {
  @Test
  void actualPurchaseReplayBusinessRejectionsAndAuthorizationAreClassifiedWithoutChangingLedger()
      throws Exception {
    long selected = ticket(1);
    long other = ticket(2);
    var user = login("demo-user-1");
    var second = login("demo-user-2");
    var admin = login("demo-admin");
    var anonymous = browser();
    try {
      var created =
          PurchaseLoadResponse.classify(buy(user, selected, "classify-first"), selected, 19900);
      assertThat(created.kind()).isEqualTo(NEW_ORDER);
      assertThat(created.reconciliationRequired()).isFalse();
      assertThat(created.orderId())
          .isEqualTo(jdbc.queryForObject("SELECT order_id FROM purchase_order", String.class));
      var replay =
          PurchaseLoadResponse.classify(buy(user, selected, "classify-first"), selected, 19900);
      assertThat(replay.kind()).isEqualTo(REPLAY);
      assertThat(replay.orderId()).isEqualTo(created.orderId());
      assertThat(
              PurchaseLoadResponse.classify(buy(user, selected, "classify-limit"), selected, 19900)
                  .kind())
          .isEqualTo(BUSINESS_REJECTION);
      assertThat(
              PurchaseLoadResponse.classify(
                      buy(second, selected, "classify-stock"), selected, 19900)
                  .kind())
          .isEqualTo(BUSINESS_REJECTION);
      assertThat(
              PurchaseLoadResponse.classify(buy(user, other, "classify-first"), other, 19900)
                  .kind())
          .isEqualTo(BUSINESS_REJECTION);
      assertThat(
              PurchaseLoadResponse.classify(
                      buy(user, Long.MAX_VALUE, "classify-missing"), Long.MAX_VALUE, 19900)
                  .kind())
          .isEqualTo(BUSINESS_REJECTION);
      assertThat(
              PurchaseLoadResponse.classify(buy(admin, selected, "classify-admin"), selected, 19900)
                  .kind())
          .isEqualTo(AUTH_FAILURE);
      assertThat(
              PurchaseLoadResponse.classify(
                      buy(anonymous, selected, "classify-anonymous"), selected, 19900)
                  .kind())
          .isEqualTo(AUTH_FAILURE);
      invariant(selected, 1, 1);
      invariant(other, 2, 0);
      assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
          .isEqualTo(1);
      assertThat(
              jdbc.queryForObject(
                  "SELECT COUNT(*) FROM idempotency_request WHERE state = 'SUCCEEDED'",
                  Integer.class))
          .isEqualTo(1);
    } finally {
      user.client.shutdownNow();
      second.client.shutdownNow();
      admin.client.shutdownNow();
      anonymous.client.shutdownNow();
    }
  }
}
