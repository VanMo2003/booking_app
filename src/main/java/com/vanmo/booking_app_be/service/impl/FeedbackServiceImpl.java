package com.vanmo.booking_app_be.service.impl;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;

import com.vanmo.booking_app_be.dto.request.FeedbackCreateRequest;
import com.vanmo.booking_app_be.dto.request.FeedbackReplyRequest;
import com.vanmo.booking_app_be.dto.request.FeedbackUpdateRequest;
import com.vanmo.booking_app_be.dto.response.FeedbackResponse;
import com.vanmo.booking_app_be.dto.response.PageResponse;
import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.Booking;
import com.vanmo.booking_app_be.entity.Customer;
import com.vanmo.booking_app_be.entity.Feedback;
import com.vanmo.booking_app_be.entity.Hotel;
import com.vanmo.booking_app_be.entity.enums.BookingStatus;
import com.vanmo.booking_app_be.entity.enums.NotificationType;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;
import com.vanmo.booking_app_be.exception.ResourceNotFoundException;
import com.vanmo.booking_app_be.mapper.FeedbackMapper;
import com.vanmo.booking_app_be.repository.BookingRepository;
import com.vanmo.booking_app_be.repository.CustomerRepository;
import com.vanmo.booking_app_be.repository.FeedbackRepository;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.FeedbackService;
import com.vanmo.booking_app_be.service.NotificationService;
import com.vanmo.booking_app_be.utils.AppLinks;
import com.vanmo.booking_app_be.utils.NotificationMessages;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class FeedbackServiceImpl implements FeedbackService {

    private final FeedbackRepository feedbackRepository;
    private final BookingRepository bookingRepository;
    private final CustomerRepository customerRepository;
    private final FeedbackMapper feedbackMapper;
    private final AccessGuard accessGuard;
    private final NotificationService notificationService;

    /** A review with this many stars or fewer is sent to the chain owner and the branch manager. */
    static final int ALERT_RATING = 2;

    @Override
    public FeedbackResponse create(FeedbackCreateRequest req) {
        Booking booking = bookingRepository
                .findById(req.getBookingId())
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found id=" + req.getBookingId()));
        Customer customer = customerRepository
                .findById(req.getCustomerId())
                .orElseThrow(() -> new ResourceNotFoundException("Customer not found id=" + req.getCustomerId()));

        // A review is a guest's word about their own finished stay. Before, only a guest was checked, and only for
        // "as themselves": staff or an owner could post five stars under any customer's name, and a guest could
        // review any booking id - a competitor's branch included - with no stay behind it.
        checkReview(
                accessGuard.currentAccount(),
                booking,
                customer,
                feedbackRepository.existsByBooking_IdAndCustomer_Id(booking.getId(), customer.getId()));

        Feedback entity = feedbackMapper.toEntity(req);
        // The day it was written, by the server's clock (Vietnam). It came from the request, so a review could be dated
        // into any period of the ratings report - or into next year.
        entity.setReviewDate(TourPricing.today());
        entity.setBooking(booking);
        entity.setCustomer(customer);
        Feedback saved = feedbackRepository.save(entity);
        refreshRating(saved);
        alertIfLow(saved, null);
        return feedbackMapper.toResponse(saved);
    }

    @Override
    public FeedbackResponse update(Long id, FeedbackUpdateRequest req) {
        Feedback entity = feedbackRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Feedback not found id=" + id));
        // Only the guest who wrote it. Any signed-in account used to be able to rewrite any review - five stars
        // to one, which also fires the low-rating alert at the branch.
        requireAuthor(entity, false);
        Integer before = entity.getRating();
        feedbackMapper.updateEntity(entity, req);
        Feedback saved = feedbackRepository.save(entity);
        refreshRating(saved);
        alertIfLow(saved, before);
        return feedbackMapper.toResponse(saved);
    }

    private void refreshRating(Feedback feedback) {
        if (feedback.getBooking() != null && feedback.getBooking().getHotel() != null) {
            feedbackRepository.refreshHotelRating(
                    feedback.getBooking().getHotel().getId());
        }
    }

    /** Tells the owner and the manager about a low review - once, when it first drops to the alert level. */
    private void alertIfLow(Feedback feedback, Integer ratingBefore) {
        Integer rating = feedback.getRating();
        boolean low = rating != null && rating <= ALERT_RATING;
        boolean wasLow = ratingBefore != null && ratingBefore <= ALERT_RATING;
        if (!low
                || wasLow
                || feedback.getBooking() == null
                || feedback.getBooking().getHotel() == null) {
            return;
        }
        Hotel hotel = feedback.getBooking().getHotel();
        List<Account> recipients = new ArrayList<>();
        if (hotel.getHotelChain() != null && hotel.getHotelChain().getAccount() != null) {
            recipients.add(hotel.getHotelChain().getAccount());
        }
        if (hotel.getAccount() != null && !recipients.contains(hotel.getAccount())) {
            recipients.add(hotel.getAccount());
        }
        notificationService.notifyAccounts(
                recipients,
                NotificationType.LOW_RATING_REVIEW,
                NotificationMessages.lowRatingReview(
                        hotel.getName(),
                        feedback.getCustomer() == null
                                ? null
                                : feedback.getCustomer().getFullName(),
                        rating,
                        feedback.getComments()),
                null,
                feedback.getBooking().getId());
    }

    @Override
    public FeedbackResponse getById(Long id) {
        Feedback entity = feedbackRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Feedback not found id=" + id));
        return feedbackMapper.toResponse(entity);
    }

    @Override
    public PageResponse<FeedbackResponse> getAll(int page, int size) {
        Pageable pageable = Paging.of(page, size, Sort.by("id").descending());
        Page<FeedbackResponse> data = feedbackRepository.findAll(pageable).map(feedbackMapper::toResponse);
        return PageResponse.from(data);
    }

    @Override
    public PageResponse<FeedbackResponse> getByHotel(Long hotelId, int page, int size) {
        Pageable pageable = Paging.of(
                page, size, Sort.by("reviewDate").descending().and(Sort.by("id").descending()));
        Page<FeedbackResponse> data =
                feedbackRepository.findByBooking_Hotel_Id(hotelId, pageable).map(feedbackMapper::toResponse);
        return PageResponse.from(data);
    }

    @Override
    public FeedbackResponse reply(Long id, FeedbackReplyRequest req) {
        Feedback entity = feedbackRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Feedback not found id=" + id));
        if (entity.getBooking() == null || entity.getBooking().getHotel() == null) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Đánh giá này không thuộc cơ sở nào");
        }
        Hotel hotel = entity.getBooking().getHotel();
        // The answer is public, so only the people who own the branch's voice may write it.
        accessGuard.requireBranchManagerEditor(hotel.getId());
        Account caller = accessGuard.currentAccount();
        entity.setReply(req.getReply().strip());
        entity.setReplyAt(LocalDateTime.now());
        entity.setRepliedBy(caller);
        Feedback saved = feedbackRepository.save(entity);
        notifyGuestOfReply(saved, hotel);
        return feedbackMapper.toResponse(saved);
    }

    /** The guest hears about the answer in the app; a walk-in guest with no account simply gets nothing. */
    private void notifyGuestOfReply(Feedback feedback, Hotel hotel) {
        Customer customer = feedback.getCustomer();
        if (customer == null || customer.getAccount() == null) {
            return;
        }
        notificationService.notify(
                customer.getAccount(),
                NotificationType.REVIEW_REPLIED,
                NotificationMessages.reviewReplied(hotel.getName(), feedback.getReply()),
                AppLinks.booking(feedback.getBooking().getId()),
                feedback.getBooking().getId());
    }

    @Override
    public void delete(Long id) {
        Feedback entity = feedbackRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Feedback not found id=" + id));
        // The author, or an admin moderating. Not the branch: a hotel deleting its bad reviews is censorship.
        requireAuthor(entity, true);
        feedbackRepository.delete(entity);
        refreshRating(entity);
    }

    private void requireAuthor(Feedback feedback, boolean adminMayModerate) {
        checkAuthor(accessGuard.currentAccount(), feedback, adminMayModerate);
    }

    static void checkAuthor(Account caller, Feedback feedback, boolean adminMayModerate) {
        if (adminMayModerate && caller.getRole() == Role.ADMIN) {
            return;
        }
        Account author =
                feedback.getCustomer() == null ? null : feedback.getCustomer().getAccount();
        if (author == null || !author.getId().equals(caller.getId())) {
            throw new AppException(ErrorCode.UN_AUTHORIZED, "Chỉ người viết đánh giá mới sửa hoặc xoá được.");
        }
    }

    static void checkReview(Account caller, Booking booking, Customer customer, boolean alreadyReviewed) {
        if (caller.getRole() != Role.CUSTOMER
                || customer.getAccount() == null
                || !customer.getAccount().getId().equals(caller.getId())) {
            throw new AppException(ErrorCode.UN_AUTHORIZED, "Chỉ khách đã ở mới viết được đánh giá của mình.");
        }
        if (booking.getCustomer() == null
                || !customer.getId().equals(booking.getCustomer().getId())) {
            throw new AppException(ErrorCode.UN_AUTHORIZED, "Đơn này không phải của bạn.");
        }
        if (booking.getBookingStatus() != BookingStatus.COMPLETED) {
            throw new IllegalArgumentException("Chỉ đánh giá được sau khi đã hoàn tất kỳ nghỉ.");
        }
        if (alreadyReviewed) {
            throw new IllegalArgumentException("Bạn đã đánh giá đơn này rồi - hãy sửa đánh giá cũ.");
        }
    }
}
