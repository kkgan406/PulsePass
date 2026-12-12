package com.pulsepass.support;

import static com.pulsepass.support.PurchaseLoadResponse.Kind.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class PurchaseLoadResponseTest {
  private static final String RECEIPT =
      "{\"orderId\":\"ORD-test\",\"ticketTypeId\":21,\"status\":\"CONFIRMED\",\"amountCent\":19900}";

  @Test
  void only201WithFalseReplayAndMatchingReceiptCountsAsNewOrder() {
    var result = PurchaseLoadResponse.classify(201, List.of("false"), RECEIPT, 21, 19900);
    assertThat(result.kind()).isEqualTo(NEW_ORDER);
    assertThat(result.orderId()).isEqualTo("ORD-test");
    assertThat(result.reconciliationRequired()).isFalse();
  }

  @Test
  void historicalReplayIsSuccessfulButNeverANewOrder() {
    var result = PurchaseLoadResponse.classify(200, List.of("true"), RECEIPT, 21, 19900);
    assertThat(result.kind()).isEqualTo(REPLAY);
    assertThat(result.orderId()).isEqualTo("ORD-test");
    assertThat(result.reconciliationRequired()).isFalse();
  }

  static Stream<List<String>> invalidHeaders() {
    return Stream.of(
        List.of(),
        List.of("true"),
        List.of("FALSE"),
        List.of("false,true"),
        List.of("false", "false"));
  }

  @ParameterizedTest
  @MethodSource("invalidHeaders")
  void ambiguousOrContradictoryCreationHeaderDoesNotProveSuccess(List<String> headers) {
    var result = PurchaseLoadResponse.classify(201, headers, RECEIPT, 21, 19900);
    assertThat(result.kind()).isEqualTo(PROTOCOL_FAILURE);
    assertThat(result.orderId()).isNull();
    assertThat(result.reconciliationRequired()).isTrue();
  }

  @Test
  void status200WithCreationHeaderDoesNotCountAsAReplay() {
    assertThat(PurchaseLoadResponse.classify(200, List.of("false"), RECEIPT, 21, 19900).kind())
        .isEqualTo(PROTOCOL_FAILURE);
  }

  static Stream<String> invalidReceipts() {
    return Stream.of(
        "",
        "null",
        "[]",
        "{}",
        "<html>failure</html>",
        RECEIPT + "{}",
        RECEIPT.replace("21", "22"),
        RECEIPT.replace("19900", "19901"),
        RECEIPT.replace("19900", "19900.0"),
        RECEIPT.replace("21", "\"21\""),
        RECEIPT.replace("CONFIRMED", "CANCELLED"),
        RECEIPT.replace("ORD-test", " "),
        RECEIPT.replace("19900", "9223372036854775808"),
        RECEIPT.replace("19900", "19900,\"amountCent\":19900"),
        RECEIPT.replace("19900", "19900,\"secret\":\"SYNTHETIC_SECRET\""));
  }

  @ParameterizedTest
  @MethodSource("invalidReceipts")
  void badOrMismatchedReceiptRequiresReconciliationInsteadOfInventingASuccess(String body) {
    var result = PurchaseLoadResponse.classify(201, List.of("false"), body, 21, 19900);
    assertThat(result.kind()).isEqualTo(PROTOCOL_FAILURE);
    assertThat(result.orderId()).isNull();
    assertThat(result.reconciliationRequired()).isTrue();
    assertThat(result.toString()).doesNotContain("SYNTHETIC_SECRET", "<html>");
  }

  @ParameterizedTest
  @CsvSource({
    "400,INVALID_REQUEST",
    "400,INVALID_PURCHASE_REQUEST",
    "400,INVALID_IDEMPOTENCY_KEY",
    "404,TICKET_TYPE_NOT_FOUND",
    "404,EVENT_NOT_FOUND",
    "409,OUT_OF_STOCK",
    "409,LIMIT_REACHED",
    "409,EVENT_NOT_ON_SALE",
    "409,IDEMPOTENCY_CONFLICT"
  })
  void onlyRecognizedStatusAndBusinessCodePairsCountAsBusinessRejection(int status, String code) {
    var result =
        PurchaseLoadResponse.classify(status, List.of(), "{\"code\":\"" + code + "\"}", 21, 19900);
    assertThat(result.kind()).isEqualTo(BUSINESS_REJECTION);
    assertThat(result.orderId()).isNull();
    assertThat(result.reconciliationRequired()).isFalse();
  }

  @Test
  void temporaryProcessingIsNeitherBusinessRejectionNorSuccess() {
    var result =
        PurchaseLoadResponse.classify(
            409, List.of(), "{\"code\":\"REQUEST_IN_PROGRESS\"}", 21, 19900);
    assertThat(result.kind()).isEqualTo(IN_PROGRESS);
    assertThat(result.reconciliationRequired()).isTrue();
  }

  @ParameterizedTest
  @ValueSource(ints = {500, 502, 503, 504})
  void allServerErrorsCountAsSystemFailuresWithUnconfirmedCommitEvenForHtmlBodies(int status) {
    var result =
        PurchaseLoadResponse.classify(status, List.of(), "jdbc:SYNTHETIC_SECRET", 21, 19900);
    assertThat(result.kind()).isEqualTo(SYSTEM_FAILURE);
    assertThat(result.reconciliationRequired()).isTrue();
    assertThat(result.toString()).doesNotContain("SYNTHETIC_SECRET", "jdbc:");
  }

  @ParameterizedTest
  @ValueSource(ints = {401, 403})
  void authenticationOrCsrfFailureIsNotATicketBusinessRejection(int status) {
    var result = PurchaseLoadResponse.classify(status, List.of(), "{}", 21, 19900);
    assertThat(result.kind()).isEqualTo(AUTH_FAILURE);
    assertThat(result.reconciliationRequired()).isFalse();
  }

  @ParameterizedTest
  @CsvSource({
    "302,OUT_OF_STOCK",
    "204,OUT_OF_STOCK",
    "409,UNKNOWN_CODE",
    "400,OUT_OF_STOCK",
    "404,REQUEST_IN_PROGRESS",
    "429,RATE_LIMITED"
  })
  void redirectsUnknownErrorsAndInconsistentPairsRemainExplicitProtocolFailures(
      int status, String code) {
    var result =
        PurchaseLoadResponse.classify(status, List.of(), "{\"code\":\"" + code + "\"}", 21, 19900);
    assertThat(result.kind()).isEqualTo(PROTOCOL_FAILURE);
    assertThat(result.reconciliationRequired()).isTrue();
  }

  @Test
  void missingTransportResultCannotBeReportedAsAZeroOrAsAProvenRollback() {
    var result = PurchaseLoadResponse.transportUnknown();
    assertThat(result.kind()).isEqualTo(TRANSPORT_UNKNOWN);
    assertThat(result.orderId()).isNull();
    assertThat(result.reconciliationRequired()).isTrue();
  }
}
