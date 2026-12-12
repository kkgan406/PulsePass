package com.pulsepass.order;

import com.pulsepass.order.domain.OrderStatus;
import java.time.Instant;

public record OrderView(
    String orderId,
    long userId,
    long ticketTypeId,
    long amountCent,
    OrderStatus status,
    Instant createdAt,
    Instant cancelledAt) {}
