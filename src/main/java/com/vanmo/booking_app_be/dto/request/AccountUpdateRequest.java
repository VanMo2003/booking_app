package com.vanmo.booking_app_be.dto.request;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class AccountUpdateRequest {

    String password;
    /** Required with {@link #password}: holding a session is not proof of knowing the password. */
    String currentPassword;

    String role; // enum name
    Boolean status;
}
