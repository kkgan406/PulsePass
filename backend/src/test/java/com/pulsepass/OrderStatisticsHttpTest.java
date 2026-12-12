package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.pulsepass.diagnostics.OrderStatisticsRepository;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderStatisticsHttpTest extends OrderHttpTestSupport {
  @MockitoSpyBean OrderStatisticsRepository repository;

  @Test
  void adminReceivesFilteredPersistentCountsWithoutPrivateOrderInformation() throws Exception {
    long one = ticket(3);
    long two = ticket(5);
    var user = login("demo-user-1");
    assertThat(buy(user, one, "private-statistics-key").statusCode()).isEqualTo(201);
    long event =
        jdbc.queryForObject("SELECT event_id FROM ticket_type WHERE id = ?", Long.class, one);
    var admin = login("demo-admin");
    var response = admin.get("/api/admin/order-statistics?eventId=" + event + "&page=0&size=1");
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
    var data = body(response);
    assertThat(Instant.parse(data.path("observedAt").asText())).isBeforeOrEqualTo(Instant.now());
    assertThat(data.path("page").asInt()).isZero();
    assertThat(data.path("size").asInt()).isEqualTo(1);
    assertThat(data.path("totalElements").asLong()).isEqualTo(1);
    assertThat(data.path("items").size()).isEqualTo(1);
    assertThat(data.path("items").get(0).path("ticketTypeId").asLong()).isEqualTo(one);
    assertThat(data.path("totals").path("totalStock").asLong()).isEqualTo(3);
    assertThat(data.path("totals").path("availableStock").asLong()).isEqualTo(2);
    assertThat(data.path("totals").path("confirmedOrders").asLong()).isEqualTo(1);
    assertThat(data.path("totals").path("cancelledOrders").asLong()).isZero();
    assertThat(response.body())
        .doesNotContain("userId", "orderId", "success_body", "private-statistics-key", "jdbc:");
    var other = body(admin.get("/api/admin/order-statistics?ticketTypeId=" + two));
    assertThat(other.path("totals").path("totalStock").asLong()).isEqualTo(5);
    assertThat(other.path("totals").path("confirmedOrders").asLong()).isZero();
    invariant(one, 3, 1);
    invariant(two, 5, 0);
  }

  @Test
  void noMatchesReturnSuccessfulEmptyStatisticsRatherThanNotFound() throws Exception {
    var response = login("demo-admin").get("/api/admin/order-statistics?eventId=" + Long.MAX_VALUE);
    assertThat(response.statusCode()).isEqualTo(200);
    var data = body(response);
    assertThat(data.path("items").isArray()).isTrue();
    assertThat(data.path("items").size()).isZero();
    assertThat(data.path("totalElements").asLong()).isZero();
    assertThat(data.path("totals").path("availableStock").asLong()).isZero();
  }

  @Test
  void unauthorizedRequestsCannotInvokeStatisticsEvenWithForgedFilters() throws Exception {
    assertThat(browser().get("/api/admin/order-statistics").statusCode()).isEqualTo(401);
    assertThat(
            login("demo-user-1")
                .get("/api/admin/order-statistics?role=ADMIN&userId=1")
                .statusCode())
        .isEqualTo(403);
    verify(repository, never()).summary(any());
    verify(repository, never()).page(any());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "eventId=0",
        "eventId=-1",
        "eventId=abc",
        "eventId=9223372036854775808",
        "ticketTypeId=0",
        "ticketTypeId=1.5",
        "page=-1",
        "page=2147483648",
        "size=0",
        "size=101",
        "size=abc",
        "eventId=",
        "eventId=1&eventId=2",
        "userId=1",
        "url=http%3A%2F%2Fexample.invalid",
        "ticketTypeId=1%20OR%201%3D1"
      })
  void invalidOrUnrecognizedQueryIsRejectedBeforeDatabaseReads(String query) throws Exception {
    error(
        login("demo-admin").get("/api/admin/order-statistics?" + query),
        400,
        "INVALID_STATISTICS_QUERY");
    verify(repository, never()).summary(any());
    verify(repository, never()).page(any());
  }

  @Test
  void dependencyFailureIsUnavailableAndDoesNotFabricateZeroStatistics() throws Exception {
    doThrow(new DataAccessResourceFailureException("jdbc:mysql://private-host/private-secret"))
        .when(repository)
        .summary(any());
    var response = login("demo-admin").get("/api/admin/order-statistics");
    error(response, 503, "DIAGNOSTICS_UNAVAILABLE");
    assertThat(response.body())
        .doesNotContain("private-host", "private-secret", "totals", "availableStock");
  }

  @Test
  void failedPageReadCannotReturnPartialTotalsAsSuccess() throws Exception {
    long ticket = ticket(3);
    doThrow(new IllegalStateException("private-statistics-failure")).when(repository).page(any());
    var response = login("demo-admin").get("/api/admin/order-statistics");
    error(response, 500, "INTERNAL_ERROR");
    assertThat(response.body())
        .doesNotContain("private-statistics-failure", "totals", "availableStock");
    invariant(ticket, 3, 0);
  }
}
