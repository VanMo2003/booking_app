package com.vanmo.booking_app_be.dto.request;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class HotelUpdateRequest {
    @jakarta.validation.constraints.NotBlank
    String name;

    @jakarta.validation.constraints.NotBlank
    String address;

    @jakarta.validation.constraints.NotBlank
    String phone;

    String description;

    @jakarta.validation.constraints.NotBlank
    String category;

    @jakarta.validation.constraints.Pattern(regexp = ImagePath.PATTERN, message = ImagePath.MESSAGE)
    String pathImage;
    // Boolean, not boolean: a request that left it out used to send false and silently switch it off.
    Boolean active;
}
