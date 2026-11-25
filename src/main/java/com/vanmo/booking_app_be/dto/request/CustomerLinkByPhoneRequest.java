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
public class CustomerLinkByPhoneRequest {

    @NotBlank
    String phoneNumber;

    /** The name given at the front desk. Must match (accents and case aside), or the profile is "not found". */
    String fullName;
}
