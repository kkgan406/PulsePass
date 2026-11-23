package com.pulsepass.order;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record CancelRequest(@NotNull @Positive Long userId) {}
