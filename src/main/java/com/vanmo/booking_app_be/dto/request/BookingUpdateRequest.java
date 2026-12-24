package com.vanmo.booking_app_be.dto.request;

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
public class BookingUpdateRequest {
    @NotNull
    LocalDate checkinDate;

    @NotNull
    LocalDate checkoutDate;

    String bookingStatus; // enum BookingStatus
    String paymentMethod; // enum PaymentMethod
    Long hotelId;
    Long customerId;
    Set<Long> bookingRooms;
    Set<Long> bookingServices;

    @PositiveOrZero
    BigDecimal totalAmount;

    @Size(max = 2000)
    String note;
}
