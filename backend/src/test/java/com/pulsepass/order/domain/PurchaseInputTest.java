package com.pulsepass.order.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class PurchaseInputTest {
  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", " ", " key", "key ", "含中文", "key/path", "key\n"})
  void rejectsMissingOrNonCanonicalKeys(String value) {
    assertThatThrownBy(() -> new IdempotencyKey(value))
        .isInstanceOf(PurchaseRuleViolation.class)
        .satisfies(
            failure ->
                assertThat(((PurchaseRuleViolation) failure).code())
                    .isEqualTo("INVALID_IDEMPOTENCY_KEY"));
  }

  @Test
  void rejectsKeysLongerThan128Characters() {
    assertThatThrownBy(() -> new IdempotencyKey("a".repeat(129)))
        .isInstanceOf(PurchaseRuleViolation.class);
  }

  @Test
  void preservesCaseAndSupportedCharactersWithoutLoggingTheKey() {
    var key = new IdempotencyKey("A.b_c-1:demo");

    assertThat(key.value()).isEqualTo("A.b_c-1:demo");
    assertThat(key).isNotEqualTo(new IdempotencyKey("a.b_c-1:demo"));
    assertThat(new IdempotencyKey("a".repeat(128)).value()).hasSize(128);
    assertThat(key.toString()).doesNotContain(key.value());
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(longs = {0L, -1L})
  void rejectsMissingOrNonPositiveTicketId(Long id) {
    assertThatThrownBy(() -> new PurchaseRequest(id))
        .isInstanceOf(PurchaseRuleViolation.class)
        .satisfies(
            failure ->
                assertThat(((PurchaseRuleViolation) failure).code())
                    .isEqualTo("INVALID_PURCHASE_REQUEST"));
  }

  @Test
  void positiveTicketIdIsTheCanonicalBusinessParameter() {
    assertThat(new PurchaseRequest(123L)).isEqualTo(new PurchaseRequest(Long.valueOf("123")));
    assertThat(new PurchaseRequest(123L)).isNotEqualTo(new PurchaseRequest(124L));
  }
}
