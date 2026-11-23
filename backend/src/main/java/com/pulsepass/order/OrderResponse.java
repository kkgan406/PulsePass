package com.pulsepass.order;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record OrderResponse(long orderId, long activityId, long ticketTypeId, long userId,
                            String status, BigDecimal priceSnapshot, OffsetDateTime createdAt) {}
