package com.vanmo.booking_app_be.dto.request;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class CustomerUpdateRequest {
    @jakarta.validation.constraints.Pattern(regexp = ImagePath.PATTERN, message = ImagePath.MESSAGE)
    String pathImage;

    @jakarta.validation.constraints.Size(max = 100)
    String fullName;
    // Same rule as on create. A PUT took any text, and the phone is what the front desk searches by and what a
    // walk-in guest claims their profile with.
    @jakarta.validation.constraints.Pattern(regexp = "0\\d{9}", message = "phải có dạng 0xxxxxxxxx")
    String phoneNumber;

    String gender;

    @jakarta.validation.constraints.Size(max = 100)
    String hometown;
}
