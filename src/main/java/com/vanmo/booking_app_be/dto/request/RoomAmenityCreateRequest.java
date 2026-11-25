package com.vanmo.booking_app_be.dto.request;

import jakarta.validation.constraints.Positive;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class RoomAmenityCreateRequest {
    Long roomId;
    Long amenityId;

    @Positive
    Integer quantity;
}
