package com.pulsepass.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PurchaseLoadOptionsTest {
  private Properties options(String mode, String vus, String tickets) {
    var properties = new Properties();
    properties.setProperty("load.mode", mode);
    properties.setProperty("load.vus", vus);
    properties.setProperty("load.tickets-per-phase", tickets);
    return properties;
  }

  @Test
  void defaultIsAnExplicitShortSmokeRatherThanAnAccidentalFormalLoad() {
    var result = PurchaseLoadOptions.read(new Properties());
    assertThat(result.mode()).isEqualTo(PurchaseLoadOptions.Mode.SMOKE);
    assertThat(result.vus()).isEqualTo(2);
    assertThat(result.ticketsPerPhase()).isEqualTo(128);
    assertThat(result.warmup()).isEqualTo(Duration.ofSeconds(1));
    assertThat(result.measured()).isEqualTo(Duration.ofSeconds(2));
  }

  @ParameterizedTest
  @ValueSource(ints = {10, 50, 100})
  void formalModeUsesOneRequiredVuTierAndFixedTenPlusThirtySeconds(int vus) {
    var result = PurchaseLoadOptions.read(options("FORMAL", Integer.toString(vus), "2048"));
    assertThat(result.mode()).isEqualTo(PurchaseLoadOptions.Mode.FORMAL);
    assertThat(result.vus()).isEqualTo(vus);
    assertThat(result.warmup()).isEqualTo(Duration.ofSeconds(10));
    assertThat(result.measured()).isEqualTo(Duration.ofSeconds(30));
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "2", "11", "101", "-1"})
  void unsupportedFormalTierCannotBeMistakenForOneOfTheThreeRequiredRuns(String vus) {
    assertThatThrownBy(() -> PurchaseLoadOptions.read(options("FORMAL", vus, "2048")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "31", "8193", "-1", "1.5", " 128", "2147483648"})
  void unsafeOrMalformedDataCapacityFailsBeforePreparingDatabase(String count) {
    assertThatThrownBy(() -> PurchaseLoadOptions.read(options("SMOKE", "2", count)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void unknownModeFailsAndUnrelatedPropertiesDoNotEnterRunOptions() {
    assertThatThrownBy(() -> PurchaseLoadOptions.read(options("SYNTHETIC_SECRET", "2", "128")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("SYNTHETIC_SECRET");
    var properties = new Properties();
    properties.setProperty("password", "SYNTHETIC_SECRET");
    assertThat(PurchaseLoadOptions.read(properties).toString()).doesNotContain("SYNTHETIC_SECRET");
  }
}
