package com.vanmo.booking_app_be.dto.request;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.entity.Feedback;
import com.vanmo.booking_app_be.mapper.FeedbackMapperImpl;

class ReviewRatingRangeTest {

    private final Validator validator =
            Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void anEditedRatingStaysBetweenOneAndFiveStars() {
        FeedbackUpdateRequest req = new FeedbackUpdateRequest();
        req.setRating(999);
        assertThat(validator.validate(req)).isNotEmpty();
        req.setRating(0);
        assertThat(validator.validate(req)).isNotEmpty();
        req.setRating(4);
        assertThat(validator.validate(req)).isEmpty();
    }

    @Test
    void editingOnlyTheWordsKeepsTheStars() {
        Feedback review = Feedback.builder().id(1L).rating(5).comments("Tot").build();
        FeedbackUpdateRequest req = new FeedbackUpdateRequest();
        req.setComments("Rat tot");

        new FeedbackMapperImpl().updateEntity(review, req);

        assertThat(review.getRating()).isEqualTo(5);
        assertThat(review.getComments()).isEqualTo("Rat tot");
    }
}
