package com.vanmo.booking_app_be.dto.request;

import java.math.BigDecimal;

import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import com.vanmo.booking_app_be.entity.Booking;
import com.vanmo.booking_app_be.entity.Service;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class BookingServiceCreateRequest {
    Booking booking;
    Service service;

    @Positive
    Long quantity;

    @PositiveOrZero
    BigDecimal total;
}
