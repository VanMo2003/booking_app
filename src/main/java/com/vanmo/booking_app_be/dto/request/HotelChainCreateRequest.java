package com.vanmo.booking_app_be.dto.request;

import jakarta.validation.constraints.NotBlank;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class HotelChainCreateRequest {
    @NotBlank
    String name;

    String description;

    @jakarta.validation.constraints.Pattern(regexp = ImagePath.PATTERN, message = ImagePath.MESSAGE)
    String pathImage;

    // Optional contact details, same as at owner registration; the new chain waits for admin review.
    String ownerName;
    // Same rule as the registration form: the review result is mailed here.
    @jakarta.validation.constraints.Email(message = "invalid email")
    String email;

    String phone;
    String address;

    @NotBlank
    String accountId;
}
