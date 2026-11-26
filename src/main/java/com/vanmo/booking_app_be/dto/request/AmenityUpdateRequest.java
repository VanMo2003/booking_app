package com.vanmo.booking_app_be.dto.request;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class AmenityUpdateRequest {
    String name;
    String description;
    // Boolean, not boolean: a request that left it out used to send false and silently switch it off.
    Boolean common;
}
