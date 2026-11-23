package com.pulsepass.ticket;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

public final class TicketDto {
    private TicketDto() {}
    public record Create(@NotBlank @Size(max=64) String name,
        @NotNull @DecimalMin("0.00") @DecimalMax("99999999.99") @Digits(integer=8, fraction=2) BigDecimal price,
        @NotNull @Min(0) @Max(2147483647) Long initialStock,
        @NotNull @Pattern(regexp="ON_SALE|CLOSED") String status) {}
    public record View(long id, long activityId, String name, BigDecimal price, String status, int total, int available) {}
}
