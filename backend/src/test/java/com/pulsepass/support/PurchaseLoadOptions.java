package com.pulsepass.support;

import java.time.Duration;
import java.util.Properties;

public record PurchaseLoadOptions(Mode mode, int vus, int ticketsPerPhase) {
  public PurchaseLoadOptions {
    if (mode == null
        || vus < 1
        || vus > 100
        || ticketsPerPhase < 32
        || ticketsPerPhase > 8192
        || (mode == Mode.FORMAL && vus != 10 && vus != 50 && vus != 100)) {
      throw new IllegalArgumentException("Invalid isolated load mode, tier or capacity");
    }
  }

  public enum Mode {
    SMOKE,
    FORMAL
  }

  public static PurchaseLoadOptions read(Properties properties) {
    if (properties == null) throw new IllegalArgumentException("Missing load options");
    String rawMode = properties.getProperty("load.mode", "SMOKE");
    Mode mode;
    if (rawMode.equals("SMOKE")) mode = Mode.SMOKE;
    else if (rawMode.equals("FORMAL")) mode = Mode.FORMAL;
    else throw new IllegalArgumentException("Unknown isolated load mode");
    return new PurchaseLoadOptions(
        mode,
        integer(properties.getProperty("load.vus", mode == Mode.SMOKE ? "2" : "10")),
        integer(
            properties.getProperty("load.tickets-per-phase", mode == Mode.SMOKE ? "128" : "2048")));
  }

  public Duration warmup() {
    return Duration.ofSeconds(mode == Mode.SMOKE ? 1 : 10);
  }

  public Duration measured() {
    return Duration.ofSeconds(mode == Mode.SMOKE ? 2 : 30);
  }

  private static int integer(String raw) {
    try {
      if (!raw.matches("[0-9]+")) throw new NumberFormatException();
      return Integer.parseInt(raw);
    } catch (NumberFormatException failure) {
      throw new IllegalArgumentException("Load numeric options must be bounded integers");
    }
  }
}
