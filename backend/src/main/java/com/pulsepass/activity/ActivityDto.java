package com.pulsepass.activity;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;

public final class ActivityDto {
    private ActivityDto() {}
    public record Create(@NotBlank @Size(max=128) String name,
                         @NotNull OffsetDateTime startsAt,
                         @NotNull OffsetDateTime saleStartsAt,
                         @NotNull OffsetDateTime saleEndsAt,
                         @NotNull @Pattern(regexp="DRAFT|ON_SALE|CLOSED") String status) {}
    public record View(long id, String name, OffsetDateTime startsAt, OffsetDateTime saleStartsAt,
                       OffsetDateTime saleEndsAt, String status) {}
}
