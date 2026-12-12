package com.pulsepass.support;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

public final class PurchaseLoadPlan {
  private final UUID runId;
  private final int vus;
  private final List<String> users;
  private final List<Long> warmup;
  private final List<Long> measured;

  public enum Phase {
    WARMUP,
    MEASURED
  }

  public record Intent(String username, long ticketId, String key) {}

  public PurchaseLoadPlan(
      UUID runId, int vus, List<String> users, List<Long> warmup, List<Long> measured) {
    if (runId == null
        || users == null
        || warmup == null
        || measured == null
        || vus < 1
        || vus > users.size()
        || users.stream().anyMatch(user -> user == null || user.isBlank())
        || new HashSet<>(users).size() != users.size()
        || warmup.isEmpty()
        || measured.isEmpty()) {
      throw new IllegalArgumentException(
          "Load plan requires independent users and nonempty phases");
    }
    var tickets = new HashSet<Long>();
    for (var phase : List.of(warmup, measured)) {
      for (Long ticket : phase) {
        if (ticket == null || ticket <= 0 || !tickets.add(ticket)) {
          throw new IllegalArgumentException(
              "Load tickets must be positive and distinct across phases");
        }
      }
    }
    this.runId = runId;
    this.vus = vus;
    this.users = List.copyOf(users);
    this.warmup = List.copyOf(warmup);
    this.measured = List.copyOf(measured);
  }

  public Intent intent(int vu, Phase phase, int iteration) {
    if (vu < 0 || vu >= vus || phase == null || iteration < 0) {
      throw new IllegalArgumentException("Invalid load worker, phase or iteration");
    }
    var tickets = phase == Phase.WARMUP ? warmup : measured;
    if (iteration >= tickets.size()) {
      throw new IllegalStateException(
          "Load data exhausted; prepare more tickets before reporting performance");
    }
    return new Intent(
        users.get(vu),
        tickets.get(iteration),
        "load:" + runId + ":" + phase.name() + ":" + vu + ":" + iteration);
  }

  public int stockPerTicket() {
    return vus;
  }
}
