package com.vanmo.booking_app_be.service.impl;

import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;

import com.vanmo.booking_app_be.dto.request.BookingServiceCreateRequest;
import com.vanmo.booking_app_be.dto.request.BookingServiceUpdateRequest;
import com.vanmo.booking_app_be.dto.response.BookingServiceResponse;
import com.vanmo.booking_app_be.dto.response.PageResponse;
import com.vanmo.booking_app_be.entity.BookingService;
import com.vanmo.booking_app_be.exception.ResourceNotFoundException;
import com.vanmo.booking_app_be.mapper.BookingServiceMapper;
import com.vanmo.booking_app_be.repository.BookingRepository;
import com.vanmo.booking_app_be.repository.BookingServiceRepository;
import com.vanmo.booking_app_be.repository.ServiceRepository;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.BookingServiceService;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class BookingServiceServiceImpl implements BookingServiceService {

    private final BookingServiceRepository bookingServiceRepository;
    private final BookingRepository bookingRepository;
    private final ServiceRepository serviceRepository;
    private final BookingServiceMapper bookingServiceMapper;
    private final AccessGuard accessGuard;

    @Override
    public BookingServiceResponse create(BookingServiceCreateRequest req) {
        // direct API entry point (BookingServiceController) - internal calls from
        // BookingServiceImpl.create() go through createBookingService() below instead,
        // since that caller has already run its own (customer-aware) access check.
        // Re-fetch the real Booking rather than trusting req.getBooking() - a client
        // calling this endpoint typically only sends {"booking": {"id": X}}, so any
        // other field (including .hotel) on that partial object is null.
        if (req.getBooking() == null || req.getBooking().getId() == null) {
            throw new IllegalArgumentException("Thiếu đơn đặt phòng.");
        }
        var booking = bookingRepository
                .findById(req.getBooking().getId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Booking not found id=" + req.getBooking().getId()));
        accessGuard.requireBranchEditor(booking.getHotel().getId());
        // The guard only covered the booking: staff of one branch could hang another branch's dịch vụ on it -
        // and a room taken that way shows as booked on the other branch's calendar.
        if (req.getService() == null || req.getService().getId() == null) {
            throw new IllegalArgumentException("Thiếu dịch vụ.");
        }
        var item = serviceRepository
                .findById(req.getService().getId())
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy dịch vụ này."));
        requireSameBranch(
                booking.getHotel().getId(),
                item.getHotel() == null ? null : item.getHotel().getId());
        // A finished booking's service lines are what the room revenue is worked out against (total minus services):
        // adding one afterwards moved money between the room and service reports of a closed period.
        BookingRoomServiceImpl.requireOpen(booking.getBookingStatus());
        req.setService(item);
        fillDefaults(req, item.getUnitPrice());
        BookingService entity = createBookingService(req);
        return bookingServiceMapper.toResponse(entity);
    }

    /** Left out, the quantity is one and the total is the service's own price for it (a null total was stored). */
    static void fillDefaults(BookingServiceCreateRequest req, java.math.BigDecimal unitPrice) {
        if (req.getQuantity() == null) {
            req.setQuantity(1L);
        }
        if (req.getTotal() == null && unitPrice != null) {
            req.setTotal(unitPrice.multiply(java.math.BigDecimal.valueOf(req.getQuantity())));
        }
    }

    public BookingService createBookingService(BookingServiceCreateRequest req) {
        BookingService entity = bookingServiceMapper.toEntity(req);
        return bookingServiceRepository.save(entity);
    }

    @Override
    public BookingServiceResponse update(Long id, BookingServiceUpdateRequest req) {
        BookingService entity = bookingServiceRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("BookingService not found id=" + id));
        accessGuard.requireBranchEditor(entity.getBooking().getHotel().getId());
        bookingServiceMapper.updateEntity(entity, req);
        return bookingServiceMapper.toResponse(bookingServiceRepository.save(entity));
    }

    @Override
    public BookingServiceResponse getById(Long id) {
        BookingService entity = bookingServiceRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("BookingService not found id=" + id));
        accessGuard.requireBranchStaffOrAbove(entity.getBooking().getHotel().getId());
        return bookingServiceMapper.toResponse(entity);
    }

    @Override
    public PageResponse<BookingServiceResponse> getAll(int page, int size) {
        accessGuard.requireAdmin();
        Pageable pageable = Paging.of(page, size, Sort.by("id").descending());
        Page<BookingServiceResponse> data =
                bookingServiceRepository.findAll(pageable).map(bookingServiceMapper::toResponse);
        return PageResponse.from(data);
    }

    @Override
    public void delete(Long id) {
        BookingService entity = bookingServiceRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("BookingService not found id=" + id));
        accessGuard.requireBranchManagerEditor(entity.getBooking().getHotel().getId());
        bookingServiceRepository.delete(entity);
    }

    static void requireSameBranch(Long bookingHotelId, Long itemHotelId) {
        if (bookingHotelId == null || !bookingHotelId.equals(itemHotelId)) {
            throw new IllegalArgumentException("Chỉ thêm được dịch vụ của chính cơ sở nhận đơn.");
        }
    }
}
