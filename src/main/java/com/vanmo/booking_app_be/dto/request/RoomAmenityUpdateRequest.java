package com.vanmo.booking_app_be.dto.request;

import jakarta.validation.constraints.Positive;

import com.vanmo.booking_app_be.entity.Room;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class RoomAmenityUpdateRequest {
    Room room;
    Long amenityId;

    @Positive
    Integer quantity;
}
