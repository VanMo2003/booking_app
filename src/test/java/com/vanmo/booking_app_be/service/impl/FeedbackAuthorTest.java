package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.Customer;
import com.vanmo.booking_app_be.entity.Feedback;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.exception.AppException;

/**
 * PUT and DELETE /feedbacks/{id} had no check: anyone signed in could rewrite a competitor's five-star reviews to one
 * star - which also fires the low-rating alert - or delete them.
 */
class FeedbackAuthorTest {

    private final Account author = Account.builder().id("a").role(Role.CUSTOMER).build();
    private final Account otherGuest =
            Account.builder().id("b").role(Role.CUSTOMER).build();
    private final Account owner =
            Account.builder().id("o").role(Role.HOTEL_OWNER).build();
    private final Account admin = Account.builder().id("ad").role(Role.ADMIN).build();

    private final Feedback review = Feedback.builder()
            .id(1L)
            .customer(Customer.builder().id(1L).account(author).build())
            .build();

    @Test
    void onlyTheAuthorEditsTheirReview() {
        assertThatCode(() -> FeedbackServiceImpl.checkAuthor(author, review, false))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> FeedbackServiceImpl.checkAuthor(otherGuest, review, false))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> FeedbackServiceImpl.checkAuthor(owner, review, false))
                .isInstanceOf(AppException.class);
        // Moderating is deleting, not rewriting someone's words.
        assertThatThrownBy(() -> FeedbackServiceImpl.checkAuthor(admin, review, false))
                .isInstanceOf(AppException.class);
    }

    @Test
    void theAuthorOrAnAdminMayDeleteButNotTheHotel() {
        assertThatCode(() -> FeedbackServiceImpl.checkAuthor(author, review, true))
                .doesNotThrowAnyException();
        assertThatCode(() -> FeedbackServiceImpl.checkAuthor(admin, review, true))
                .doesNotThrowAnyException();

        // A branch deleting its own bad reviews is exactly what must not happen.
        assertThatThrownBy(() -> FeedbackServiceImpl.checkAuthor(owner, review, true))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> FeedbackServiceImpl.checkAuthor(otherGuest, review, true))
                .isInstanceOf(AppException.class);
    }

    @Test
    void aReviewWithNoAccountBehindItHasNoAuthorToMatch() {
        Feedback walkIn = Feedback.builder()
                .id(2L)
                .customer(Customer.builder().id(2L).build())
                .build();

        assertThatThrownBy(() -> FeedbackServiceImpl.checkAuthor(author, walkIn, false))
                .isInstanceOf(AppException.class);
    }
}
