package com.vanmo.booking_app_be.service.impl;

import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;

import com.vanmo.booking_app_be.dto.request.BookingRoomCreateRequest;
import com.vanmo.booking_app_be.dto.request.BookingRoomUpdateRequest;
import com.vanmo.booking_app_be.dto.response.BookingRoomResponse;
import com.vanmo.booking_app_be.dto.response.PageResponse;
import com.vanmo.booking_app_be.entity.BookingRoom;
import com.vanmo.booking_app_be.entity.enums.BookingStatus;
import com.vanmo.booking_app_be.entity.enums.RoomStatus;
import com.vanmo.booking_app_be.exception.ResourceNotFoundException;
import com.vanmo.booking_app_be.mapper.BookingRoomMapper;
import com.vanmo.booking_app_be.repository.BookingRepository;
import com.vanmo.booking_app_be.repository.BookingRoomRepository;
import com.vanmo.booking_app_be.repository.RoomRepository;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.BookingRoomService;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class BookingRoomServiceImpl implements BookingRoomService {

    private final BookingRoomRepository bookingRoomRepository;
    private final BookingRepository bookingRepository;
    private final RoomRepository roomRepository;
    private final BookingRoomMapper bookingRoomMapper;
    private final AccessGuard accessGuard;

    @Override
    @org.springframework.transaction.annotation.Transactional
    public BookingRoomResponse create(BookingRoomCreateRequest req) {
        // direct API entry point (BookingRoomController) - internal calls from
        // BookingServiceImpl.create() go through createBookingRoom() below instead,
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
        // The guard only covered the booking: staff of one branch could hang another branch's phòng on it -
        // and a room taken that way shows as booked on the other branch's calendar.
        if (req.getRoom() == null || req.getRoom().getId() == null) {
            throw new IllegalArgumentException("Thiếu phòng.");
        }
        var item = roomRepository
                .findById(req.getRoom().getId())
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy phòng này."));
        requireSameBranch(
                booking.getHotel().getId(),
                item.getHotel() == null ? null : item.getHotel().getId());
        // This endpoint skipped every rule POST /bookings applies: a room under maintenance, a room another guest
        // already holds for those nights, or a cancelled booking all took the room. Same lock-then-check order.
        roomRepository.lockForBooking(java.util.List.of(item.getId()));
        checkRoomFits(
                booking.getBookingStatus(),
                item.getStatus(),
                bookingRoomRepository.existsRoomBookedByOthers(
                        item.getId(), booking.getCheckinDate(), booking.getCheckoutDate(), booking.getId()));
        req.setRoom(item);
        BookingRoom entity = createBookingRoom(req);
        return bookingRoomMapper.toResponse(entity);
    }

    public BookingRoom createBookingRoom(BookingRoomCreateRequest req) {
        BookingRoom entity = bookingRoomMapper.toEntity(req);
        return bookingRoomRepository.save(entity);
    }

    @Override
    public BookingRoomResponse update(Long id, BookingRoomUpdateRequest req) {
        BookingRoom entity = bookingRoomRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("BookingRoom not found id=" + id));
        accessGuard.requireBranchEditor(entity.getBooking().getHotel().getId());
        bookingRoomMapper.updateEntity(entity, req);
        return bookingRoomMapper.toResponse(bookingRoomRepository.save(entity));
    }

    @Override
    public BookingRoomResponse getById(Long id) {
        BookingRoom entity = bookingRoomRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("BookingRoom not found id=" + id));
        accessGuard.requireBranchStaffOrAbove(entity.getBooking().getHotel().getId());
        return bookingRoomMapper.toResponse(entity);
    }

    @Override
    public PageResponse<BookingRoomResponse> getAll(int page, int size) {
        accessGuard.requireAdmin();
        Pageable pageable = Paging.of(page, size, Sort.by("id").descending());
        Page<BookingRoomResponse> data = bookingRoomRepository.findAll(pageable).map(bookingRoomMapper::toResponse);
        return PageResponse.from(data);
    }

    @Override
    public void delete(Long id) {
        BookingRoom entity = bookingRoomRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("BookingRoom not found id=" + id));
        accessGuard.requireBranchManagerEditor(entity.getBooking().getHotel().getId());
        bookingRoomRepository.delete(entity);
    }

    static void checkRoomFits(BookingStatus bookingStatus, RoomStatus roomStatus, boolean bookedByOthers) {
        requireOpen(bookingStatus);
        if (roomStatus == RoomStatus.MAINTENANCE) {
            throw new IllegalArgumentException("Phòng đang bảo trì.");
        }
        if (bookedByOthers) {
            throw new IllegalArgumentException("Phòng đã có người đặt trong khoảng ngày của đơn.");
        }
    }

    static void requireOpen(BookingStatus bookingStatus) {
        if (bookingStatus == BookingStatus.CANCELED || bookingStatus == BookingStatus.COMPLETED) {
            throw new IllegalStateException("Đơn đã huỷ hoặc đã hoàn tất nên không thêm được.");
        }
    }

    static void requireSameBranch(Long bookingHotelId, Long itemHotelId) {
        if (bookingHotelId == null || !bookingHotelId.equals(itemHotelId)) {
            throw new IllegalArgumentException("Chỉ thêm được phòng của chính cơ sở nhận đơn.");
        }
    }
}
