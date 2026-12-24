package com.vanmo.booking_app_be.dto.request;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;

class ImagePathTest {

    private final Validator validator =
            Validation.buildDefaultValidatorFactory().getValidator();

    private boolean accepted(String path) {
        DishUpdateRequest req = new DishUpdateRequest();
        req.setPathImage(path);
        return validator.validateProperty(req, "pathImage").isEmpty();
    }

    @Test
    void storedFilesAndWebAddressesAreImages() {
        assertThat(accepted(null)).isTrue();
        assertThat(accepted("")).isTrue(); // clears the photo
        assertThat(accepted("/uploads/hotels/3f2a.jpg")).isTrue();
        assertThat(accepted("uploads/rooms/test_1.png")).isTrue();
        assertThat(accepted("https://images.unsplash.com/photo-1?w=1200&q=75")).isTrue();
        assertThat(accepted("http://localhost:8080/booking-app/api/v1/uploads/hotels/a.webp"))
                .isTrue();
    }

    @Test
    void scriptsInlineDataAndLocalFilesAreNot() {
        assertThat(accepted("javascript:alert(1)")).isFalse();
        assertThat(accepted("data:image/png;base64,iVBORw0KGgo")).isFalse();
        assertThat(accepted("file:///etc/passwd")).isFalse();
        assertThat(accepted("https://x.test/" + "a".repeat(3000))).isFalse();
    }
}
