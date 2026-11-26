package com.vanmo.booking_app_be.dto.request;

import static com.vanmo.booking_app_be.entity.enums.BookingStatus.PENDING;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class BookingCreateRequest {
    @NotNull
    LocalDate checkinDate;

    @NotNull
    LocalDate checkoutDate;

    @Builder.Default
    String bookingStatus = PENDING.name();

    String paymentMethod;
    //    String paymentStatus;
    Long hotelId;
    Long customerId;
    Set<Long> rooms;
    Set<Long> services;

    @PositiveOrZero
    BigDecimal totalAmount;

    @Size(max = 2000)
    String note;
}
