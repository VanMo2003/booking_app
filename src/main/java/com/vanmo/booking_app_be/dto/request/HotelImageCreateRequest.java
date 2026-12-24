package com.vanmo.booking_app_be.dto.request;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class HotelImageCreateRequest {
    @jakarta.validation.constraints.Pattern(regexp = ImagePath.PATTERN, message = ImagePath.MESSAGE)
    String pathImage;

    Long hotelId;
}
