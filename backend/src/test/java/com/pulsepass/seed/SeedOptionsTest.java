package com.pulsepass.seed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class SeedOptionsTest {
  @ParameterizedTest
  @MethodSource("invalidPasswords")
  void rejectsInvalidPasswordWithoutIncludingItInError(String password) {
    assertThatThrownBy(() -> new SeedOptions(password, 0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Seed password must have at least 12 characters and at most 72 UTF-8 bytes");
  }

  static Stream<Arguments> invalidPasswords() {
    return Stream.of(
        Arguments.of((String) null),
        Arguments.of(""),
        Arguments.of(" ".repeat(12)),
        Arguments.of("a".repeat(11)),
        Arguments.of("a".repeat(73)),
        Arguments.of("测".repeat(25)));
  }

  @ParameterizedTest
  @ValueSource(ints = {-1, 10001})
  void rejectsLoadUserCountOutsideSupportedRange(int count) {
    assertThatThrownBy(() -> new SeedOptions("synthetic-test-password", count))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Load user count must be between 0 and 10000");
  }

  @Test
  void acceptsBoundariesAndKeepsPasswordOutOfDescription() {
    var minimum = new SeedOptions("a".repeat(12), 0);
    var maximum = new SeedOptions("测".repeat(24), 10000);

    assertThat(minimum.loadUsers()).isZero();
    assertThat(maximum.loadUsers()).isEqualTo(10000);
    assertThat(maximum.password()).isEqualTo("测".repeat(24));
    assertThat(maximum.toString()).doesNotContain("测".repeat(24));
  }
}
