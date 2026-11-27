package com.vanmo.booking_app_be.repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.vanmo.booking_app_be.dto.response.FeedbackRow;
import com.vanmo.booking_app_be.entity.Feedback;

public interface FeedbackRepository extends JpaRepository<Feedback, Long> {
    /** Reviews of the branches' bookings written in [from, to], newest first. */
    @Query("select new com.vanmo.booking_app_be.dto.response.FeedbackRow("
            + "f.id, b.id, h.id, h.name, c.fullName, f.rating, f.comments, f.reviewDate) "
            + "from Feedback f join f.booking b join b.hotel h join f.customer c "
            + "where h.id in :hotelIds and f.reviewDate between :from and :to "
            + "order by f.reviewDate desc, f.id desc")
    List<FeedbackRow> findForReport(
            @Param("hotelIds") Collection<Long> hotelIds, @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** Every review of one branch, newest first - what the AI review digest reads. */
    @Query("select new com.vanmo.booking_app_be.dto.response.FeedbackRow("
            + "f.id, b.id, h.id, h.name, c.fullName, f.rating, f.comments, f.reviewDate) "
            + "from Feedback f join f.booking b join b.hotel h join f.customer c "
            + "where h.id = :hotelId order by f.reviewDate desc, f.id desc")
    List<FeedbackRow> findByHotel(@Param("hotelId") Long hotelId);

    /** One branch's reviews as rows the app shows, newest first. */
    Page<Feedback> findByBooking_Hotel_Id(Long hotelId, Pageable pageable);

    boolean existsByBooking_IdAndCustomer_Id(Long bookingId, Long customerId);

    /**
     * Sets the branch's {@code rating} to the average of its reviews, one decimal (0 with none). Nothing ever wrote it:
     * every branch created in the app showed 0 stars however its guests rated it, and the AI search ranked by it.
     */
    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Modifying
    @Query("update Hotel h set h.rating = coalesce((select round(avg(f.rating), 1) from Feedback f join f.booking b"
            + " where b.hotel.id = :hotelId), 0.0) where h.id = :hotelId")
    int refreshHotelRating(@Param("hotelId") Long hotelId);

    /** The same for every branch that has reviews - run once at startup for what was written before. */
    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Modifying
    @Query("update Hotel h set h.rating = (select round(avg(f.rating), 1) from Feedback f join f.booking b"
            + " where b.hotel.id = h.id) where exists (select 1 from Feedback f2 join f2.booking b2"
            + " where b2.hotel.id = h.id)")
    int refreshAllHotelRatings();
}
