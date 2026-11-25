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
    int rating;

    @Size(max = 2000)
    String comments;

    LocalDate reviewDate = LocalDate.now();
}
