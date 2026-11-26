package com.vanmo.booking_app_be.dto.request;

import java.time.LocalDate;

import jakarta.validation.constraints.Size;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class FeedbackUpdateRequest {
    // Integer with a range: an int here took 0 when left out (a review edited to zero stars) and any number sent -
    // 999 or -10 - straight into every rating average.
    @jakarta.validation.constraints.Min(1)
    @jakarta.validation.constraints.Max(5)
    Integer rating;

    @Size(max = 2000)
    String comments;

    LocalDate reviewDate = LocalDate.now();
}
