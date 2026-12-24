package com.vanmo.booking_app_be.dto.request;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.validation.constraints.PositiveOrZero;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class ReportCreateRequest {
    Long hotelId;
    LocalDate reportingMonth;

    @PositiveOrZero
    BigDecimal totalRevenue;

    @PositiveOrZero
    Integer totalBooking;

    @PositiveOrZero
    Integer totalService;
}
