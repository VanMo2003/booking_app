package com.vanmo.booking_app_be.service.impl;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.transaction.Transactional;

import org.springframework.data.domain.*;

import com.vanmo.booking_app_be.dto.request.BookingCreateRequest;
import com.vanmo.booking_app_be.dto.request.BookingRoomCreateRequest;
import com.vanmo.booking_app_be.dto.request.BookingServiceCreateRequest;
import com.vanmo.booking_app_be.dto.request.BookingUpdateRequest;
import com.vanmo.booking_app_be.dto.response.*;
import com.vanmo.booking_app_be.entity.*;
import com.vanmo.booking_app_be.entity.enums.BookingStatus;
import com.vanmo.booking_app_be.entity.enums.ChatSide;
import com.vanmo.booking_app_be.entity.enums.NotificationType;
import com.vanmo.booking_app_be.entity.enums.PaymentMethod;
import com.vanmo.booking_app_be.entity.enums.PaymentStatus;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.entity.enums.RoomStatus;
import com.vanmo.booking_app_be.entity.enums.TourBookingStatus;
import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;
import com.vanmo.booking_app_be.exception.ResourceNotFoundException;
import com.vanmo.booking_app_be.mapper.*;
import com.vanmo.booking_app_be.repository.*;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.BookingService;
import com.vanmo.booking_app_be.service.NotificationService;
import com.vanmo.booking_app_be.utils.AppLinks;
import com.vanmo.booking_app_be.utils.NotificationMessages;

import lombok.RequiredArgsConstructor;

@org.springframework.stereotype.Service
@RequiredArgsConstructor
public class BookingServiceImpl implements BookingService {

    private final BookingRepository bookingRepository;
    private final BookingRoomServiceImpl bookingRoomServiceImpl;
    private final BookingServiceServiceImpl bookingServiceServiceImpl;
    private final BookingMapper bookingMapper;
    private final HotelRepository hotelRepository;
    private final CustomerRepository customerRepository;
    private final RoomRepository roomRepository;
    private final ServiceRepository serviceRepository;
    private final RoomMapper roomMapper;
    private final ServiceMapper serviceMapper;
    private final BookingRoomMapper bookingRoomMapper;
    private final BookingServiceMapper bookingServiceMapper;
    private final BookingRoomRepository bookingRoomRepository;
    private final AccessGuard accessGuard;
    private final TourBookingRepository tourBookingRepository;
    private final NotificationService notificationService;
    private final ConversationRepository conversationRepository;

    /** Vietnam time, like every other date the app shows. */
    private static final java.time.ZoneId CHAT_ZONE = java.time.ZoneId.of("Asia/Ho_Chi_Minh");

    private static final java.time.format.DateTimeFormatter STAY_DAY =
            java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private static final int MAX_STAY_DAYS_AHEAD = 365;

    private static final int MAX_NIGHTS = 30;

    /** Unconfirmed bookings a guest may hold at once, across all branches. */
    static final int MAX_OPEN_GUEST_BOOKINGS = 5;

    private static final String CHAT_BOOKING_NOTE = "Đặt qua trợ lý AI trong tin nhắn.";

    private static final java.util.Set<BookingStatus> OPEN_BOOKING_STATUSES =
            java.util.EnumSet.of(BookingStatus.PENDING, BookingStatus.CONFIRMED);

    @Override
    @Transactional
    public BookingResponse create(BookingCreateRequest req) {
        if (req.getRooms() == null || req.getRooms().isEmpty()) {
            throw invalidBooking("Chọn ít nhất một phòng.");
        }

        if (req.getCheckinDate() == null || req.getCheckoutDate() == null) {
            throw invalidBooking("Chọn ngày nhận và ngày trả phòng.");
        }
        if (req.getCheckinDate().isAfter(req.getCheckoutDate())
                || req.getCheckinDate().isEqual(req.getCheckoutDate())) {
            throw new IllegalArgumentException("Ngày trả phòng phải sau ngày nhận phòng.");
        }

        roomRepository.lockForBooking(req.getRooms());
        for (Long roomId : req.getRooms()) {
            boolean isBooked =
                    bookingRoomRepository.existsRoomBooked(roomId, req.getCheckinDate(), req.getCheckoutDate());

            if (isBooked) {
                throw new IllegalStateException("Phòng mã " + roomId + " đã có khách trong khoảng ngày này.");
            }
        }

        if (req.getHotelId() == null || req.getCustomerId() == null) {
            throw invalidBooking("Thiếu cơ sở hoặc khách của đơn.");
        }
        // Parsed here so a missing method is cash (it failed the entity's @NotNull at save, a 500) and an unknown one
        // gets the Vietnamese message instead of Java's "No enum constant".
        req.setPaymentMethod(
                req.getPaymentMethod() == null || req.getPaymentMethod().isBlank()
                        ? PaymentMethod.CASH.name()
                        : parsePaymentMethod(req.getPaymentMethod()).name());
        if (req.getBookingStatus() != null) {
            try {
                BookingStatus.valueOf(req.getBookingStatus());
            } catch (IllegalArgumentException e) {
                throw invalidBooking("Trạng thái đơn không hợp lệ: " + req.getBookingStatus());
            }
        }
        Hotel hotel = hotelRepository
                .findById(req.getHotelId())
                .orElseThrow(() -> invalidBooking("Không có cơ sở mã " + req.getHotelId() + "."));
        Customer customer = customerRepository
                .findById(req.getCustomerId())
                .orElseThrow(() -> invalidBooking("Không có khách mã " + req.getCustomerId() + "."));

        Account caller = accessGuard.currentAccount();
        if (caller.getRole() == Role.CUSTOMER) {
            if (customer == null
                    || customer.getAccount() == null
                    || !customer.getAccount().getId().equals(caller.getId())) {
                throw new AppException(ErrorCode.UN_AUTHORIZED, "Khách chỉ đặt được cho chính mình.");
            }
        } else {
            accessGuard.requireBranchEditor(req.getHotelId());
        }

        // Every room and service must exist and belong to THIS branch: ids came from the client, and a room of
        // another branch (or a missing id saved as a null line) is not something the guest can book here.
        List<Room> rooms = roomsOf(hotel, req.getRooms());
        List<com.vanmo.booking_app_be.entity.Service> services = servicesOf(hotel, req.getServices());
        long nights = ChronoUnit.DAYS.between(req.getCheckinDate(), req.getCheckoutDate());
        BigDecimal quoted = quote(rooms, services, nights);

        Booking booking = bookingMapper.toEntity(req);
        booking.setHotel(hotel);
        booking.setCustomer(customer);
        if (caller.getRole() == Role.CUSTOMER) {
            checkGuestStay(req.getCheckinDate(), req.getCheckoutDate(), TourPricing.today());
            requireOpenForGuests(hotel);
            // Each stay is capped, but nothing capped how many: one account could block every room of a branch.
            if (bookingRepository.countByCustomer_IdAndBookingStatus(customer.getId(), BookingStatus.PENDING)
                    >= MAX_OPEN_GUEST_BOOKINGS) {
                throw invalidBooking("Bạn đang có " + MAX_OPEN_GUEST_BOOKINGS
                        + " đơn chờ xác nhận - hãy đợi cơ sở xác nhận hoặc huỷ bớt trước khi đặt thêm.");
            }
            // Both used to come from the request: a guest could book at 1 đ, or create the booking already
            // CONFIRMED - or COMPLETED, which the revenue reports count.
            booking.setBookingStatus(BookingStatus.PENDING);
            booking.setTotalAmount(quoted);
        } else {
            booking.setHandledBy(caller);
            if (booking.getBookingStatus() == null) {
                booking.setBookingStatus(BookingStatus.PENDING);
            }
            if (booking.getBookingStatus() != BookingStatus.PENDING
                    && booking.getBookingStatus() != BookingStatus.CONFIRMED) {
                throw invalidBooking("Đơn mới chỉ có thể ở trạng thái chờ xác nhận hoặc đã xác nhận.");
            }
            // The front desk may agree a price (a regular, a group); left empty, it is the list price.
            if (booking.getTotalAmount() == null) {
                booking.setTotalAmount(quoted);
            }
        }

        applyPaymentMethod(booking, booking.getPaymentMethod());

        bookingRepository.save(booking);
        BookingResponse bookingResponse = bookingMapper.toResponse(booking);
        List<BookingRoomResponse> bookingRoomResponses = new ArrayList<>();
        List<BookingServiceResponse> bookingServiceResponses = new ArrayList<>();

        for (Room room : rooms) {
            BookingRoomCreateRequest roomCreateRequest = new BookingRoomCreateRequest();
            roomCreateRequest.setBooking(booking);
            roomCreateRequest.setRoom(room);
            BookingRoom bookingRoom = bookingRoomServiceImpl.createBookingRoom(roomCreateRequest);

            BookingRoomResponse bookingRoomResponse = bookingRoomMapper.toResponse(bookingRoom);
            RoomInfoResponse roomInfoResponse = roomMapper.toInfoResponse(bookingRoom.getRoom());
            bookingRoomResponse.setRoomInfo(roomInfoResponse);
            bookingRoomResponses.add(bookingRoomResponse);
        }

        for (com.vanmo.booking_app_be.entity.Service bookedService : services) {
            long quantity = 1L;

            BookingServiceCreateRequest serviceCreateRequest = new BookingServiceCreateRequest();
            serviceCreateRequest.setBooking(booking);
            serviceCreateRequest.setService(bookedService);
            serviceCreateRequest.setQuantity(quantity);
            // line total, so the revenue-by-service report has something to sum
            serviceCreateRequest.setTotal(
                    bookedService == null || bookedService.getUnitPrice() == null
                            ? BigDecimal.ZERO
                            : bookedService.getUnitPrice().multiply(BigDecimal.valueOf(quantity)));
            com.vanmo.booking_app_be.entity.BookingService bookingService =
                    bookingServiceServiceImpl.createBookingService(serviceCreateRequest);

            BookingServiceResponse bookingServiceResponse = bookingServiceMapper.toResponse(bookingService);
            ServiceInfoResponse serviceInfoResponse = serviceMapper.toInfoResponse(bookingService.getService());
            bookingServiceResponse.setServiceInfo(serviceInfoResponse);
            bookingServiceResponses.add(bookingServiceResponse);
        }

        bookingResponse.setBookingRooms(bookingRoomResponses);
        bookingResponse.setBookingServices(bookingServiceResponses);

        return bookingResponse;
    }

    @Override
    @Transactional
    public BookingResponse update(Long id, BookingUpdateRequest req) {
        Booking entity = bookingRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found id=" + id));
        requireBookingEditor(entity);
        if (accessGuard.currentAccount().getRole() == Role.CUSTOMER && changesMoreThanTheNote(req)) {
            // The app only offers this screen to the branch team. Through the API a guest could set their own
            // booking's status (CONFIRMED, COMPLETED), its total, its dates without an availability check, or
            // move it to another branch or customer.
            throw new AppException(
                    ErrorCode.UN_AUTHORIZED,
                    "Khách chỉ sửa được ghi chú của đơn. Đổi ngày, phòng hay muốn huỷ đơn hãy nhắn cơ sở hoặc"
                            + " dùng nút Huỷ đơn.");
        }
        if (req.getBookingStatus() != null
                && !req.getBookingStatus().equals(entity.getBookingStatus().name())) {
            // Through PUT the branch could set any status: a cancellation with no canceledAt/canceledBy (the
            // cancellation report reads both), COMPLETED straight away, or a cancelled booking back to PENDING
            // on rooms that were resold meanwhile.
            throw invalidBooking("Đổi trạng thái đơn bằng nút Xác nhận, Huỷ hoặc Hoàn tất.");
        }
        boolean settled = entity.getBookingStatus() == BookingStatus.CANCELED
                || entity.getBookingStatus() == BookingStatus.COMPLETED;
        if (settled && changesMoreThanTheNote(withoutStatus(req))) {
            throw invalidBooking("Đơn đã " + (entity.getBookingStatus() == BookingStatus.CANCELED ? "huỷ" : "hoàn tất")
                    + " - chỉ sửa được ghi chú.");
        }
        checkPaidMethodKept(entity.getPaymentStatus(), entity.getPaymentMethod(), req.getPaymentMethod());
        applyStayChange(entity, req);
        PaymentMethod previousMethod = entity.getPaymentMethod();
        bookingMapper.updateEntity(entity, req);
        // A new method on an unpaid booking needs its matching payment state (no VNPay timer on a cash booking).
        if (entity.getPaymentMethod() != previousMethod && entity.getPaymentStatus() != PaymentStatus.PAID) {
            applyPaymentMethod(entity, entity.getPaymentMethod());
        }
        return bookingMapper.toResponse(bookingRepository.save(entity));
    }

    /** Bao nhiêu đơn gần nhất được đưa vào prompt của trợ lý; khớp với bên đơn tour. */
    private static final int ASSISTANT_HISTORY = 5;

    @Override
    @Transactional
    public List<BookingResponse> recentForAssistant(Long customerId, Long hotelId) {
        return bookingRepository
                .findByCustomer_IdAndHotel_IdOrderByIdDesc(customerId, hotelId, PageRequest.of(0, ASSISTANT_HISTORY))
                .stream()
                .map(this::convertToBookingResponse)
                .toList();
    }

    @Override
    public BookingResponse getById(Long id) {
        Booking booking = bookingRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found id=" + id));
        requireBookingAccess(booking);

        return convertToBookingResponse(booking);
    }

    @Override
    public List<ListBookingResponse> getAllByHotel(Long hotelId, String bookingStatus) {
        accessGuard.requireBranchStaffOrAbove(hotelId);
        return bookingRepository.findAllByHotel_Id(hotelId).stream()
                .map(this::convertToListBookingResponse)
                .toList();
    }

    @Override
    public List<ListBookingResponse> getAllByCustomer(Long customerId, String bookingStatus) {
        Account caller = accessGuard.currentAccount();
        if (caller.getRole() == Role.CUSTOMER) {
            Customer customer = customerRepository
                    .findById(customerId)
                    .orElseThrow(() -> new ResourceNotFoundException("Customer not found id=" + customerId));
            if (customer.getAccount() == null || !customer.getAccount().getId().equals(caller.getId())) {
                throw new AppException(ErrorCode.UN_AUTHORIZED);
            }
        }
        List<Booking> bookings = bookingStatus.isEmpty()
                ? bookingRepository.findAllByCustomer_Id(customerId)
                : bookingRepository.findAllByCustomer_IdAndBookingStatus(
                        customerId, BookingStatus.valueOf(bookingStatus));
        // The branch side sees the guest's stays at its own branches only. Any staff account used to get the guest's
        // whole history - every other chain's branches, dates and amounts included.
        if (caller.getRole() != Role.CUSTOMER && caller.getRole() != Role.ADMIN) {
            Map<Long, Boolean> visible = new HashMap<>();
            bookings = bookings.stream()
                    .filter(b -> b.getHotel() != null
                            && visible.computeIfAbsent(
                                    b.getHotel().getId(), id -> accessGuard.canSeeBranch(caller, id)))
                    .toList();
        }
        return bookings.stream().map(this::convertToListBookingResponse).toList();
    }

    ListBookingResponse convertToListBookingResponse(Booking booking) {
        ListBookingResponse listBookingResponse = bookingMapper.toListResponse(booking);
        List<BookingRoomResponse> bookingRoomResponses = booking.getBookingRooms().stream()
                .map(this::convertToBookingRoomResponse)
                .toList();

        List<BookingServiceResponse> bookingServiceResponses = booking.getBookingServices().stream()
                .map(this::convertToBookingServiceResponse)
                .toList();

        listBookingResponse.setBookingRooms(bookingRoomResponses);
        listBookingResponse.setBookingServices(bookingServiceResponses);

        return listBookingResponse;
    }

    @Override
    public void delete(Long id) {
        Booking entity = bookingRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found id=" + id));
        accessGuard.requireBranchManagerEditor(entity.getHotel().getId());
        bookingRepository.delete(entity);
    }

    @Override
    @Transactional
    public BookingResponse confirmBooking(Long id) {
        Booking booking =
                bookingRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        requireBookingEditor(booking);
        requireBranchSide("xác nhận hay hoàn tất đơn");
        // These answered 404 "not found" for a booking that was found - in a state the step does not apply to.
        if (booking.getBookingStatus().equals(BookingStatus.COMPLETED)) {
            throw invalidBooking("Đơn đã hoàn tất.");
        } else if (booking.getBookingStatus().equals(BookingStatus.CANCELED)) {
            throw invalidBooking("Đơn đã huỷ.");
        } else {
            booking.setBookingStatus(BookingStatus.CONFIRMED);
        }

        bookingRepository.saveAndFlush(booking);
        tellGuest(
                booking,
                NotificationMessages.bookingConfirmed(
                        booking.getId(), booking.getHotel().getName()));

        return convertToBookingResponse(booking);
    }

    /**
     * When the money came in, which the collections report (cash basis) reads. Pressing "paid" again on a paid
     * booking used to move it to today; taking a booking back from PAID left the old time behind.
     */
    static java.time.LocalDateTime paidAtAfter(
            PaymentStatus before, PaymentStatus after, java.time.LocalDateTime paidAt, java.time.LocalDateTime now) {
        if (after != PaymentStatus.PAID) {
            return null;
        }
        return before == PaymentStatus.PAID && paidAt != null ? paidAt : now;
    }

    /**
     * {@code PUT /bookings/{id}/payment-method} refuses a paid booking (1019), but the same change through the edit
     * screen went straight in: a VNPay-paid booking could be relabelled cash, which moved it in the payment-channel
     * report. Re-sending the current method is fine.
     */
    static void checkPaidMethodKept(PaymentStatus status, PaymentMethod current, String requested) {
        if (status == PaymentStatus.PAID
                && requested != null
                && !requested.isBlank()
                && (current == null || !current.name().equalsIgnoreCase(requested.strip()))) {
            throw new AppException(
                    ErrorCode.PAYMENT_METHOD_LOCKED, "Đơn đã thanh toán nên không đổi được phương thức thanh toán.");
        }
    }

    /**
     * A guest's own cancel button stops where money or the stay itself is involved. A paid booking cancelled by the
     * guest left the money with the branch and the booking out of every revenue report, with no refund recorded;
     * from the check-in day on, cancelling dropped a stay the branch may already be hosting. Both go through the
     * branch, which can still cancel.
     */
    static void checkGuestCancel(PaymentStatus paymentStatus, java.time.LocalDate checkin, java.time.LocalDate today) {
        if (paymentStatus == PaymentStatus.PAID) {
            throw new IllegalStateException("Đơn đã thanh toán - hãy liên hệ cơ sở để huỷ và hoàn tiền.");
        }
        if (checkin != null && !checkin.isAfter(today)) {
            throw new IllegalStateException("Đã đến ngày nhận phòng - hãy liên hệ cơ sở nếu muốn huỷ.");
        }
    }

    @Override
    public BookingResponse cancelBooking(Long id) {
        Booking booking =
                bookingRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        requireBookingEditor(booking);
        // Rooms sold with a tour go with the tour order: cancelling that order frees them (and tells the other side).
        tourBookingRepository
                .findFirstByBooking_IdAndStatusIn(
                        id, EnumSet.of(TourBookingStatus.PENDING, TourBookingStatus.CONFIRMED))
                .ifPresent(tour -> {
                    throw new AppException(
                            ErrorCode.TOUR_BOOKING_INVALID,
                            "Phòng này thuộc đơn tour #" + tour.getId() + ". Huỷ đơn tour để huỷ cả phòng.");
                });
        if (booking.getBookingStatus().equals(BookingStatus.COMPLETED)) {
            throw invalidBooking("Đơn đã hoàn tất, không huỷ được.");
        } else if (booking.getBookingStatus().equals(BookingStatus.CANCELED)) {
            // Cancelling again overwrote who cancelled and when - the cancellation report's side and lead time - and
            // told the guest a second time.
            throw invalidBooking("Đơn đã huỷ.");
        } else {
            if (accessGuard.currentAccount().getRole() == Role.CUSTOMER) {
                checkGuestCancel(booking.getPaymentStatus(), booking.getCheckinDate(), TourPricing.today());
            }
            booking.setBookingStatus(BookingStatus.CANCELED);
            booking.setCanceledAt(new Date());
            booking.setCanceledBy(
                    accessGuard.currentAccount().getRole() == Role.CUSTOMER ? ChatSide.CUSTOMER : ChatSide.HOTEL);
        }

        bookingRepository.saveAndFlush(booking);
        if (booking.getCanceledBy() == ChatSide.HOTEL) {
            tellGuest(
                    booking,
                    NotificationMessages.bookingCanceledByHotel(
                            booking.getId(), booking.getHotel().getName()));
        }

        return convertToBookingResponse(booking);
    }

    /** The guest hears about what the branch did to their booking (walk-in guests have no account). */
    private void tellGuest(Booking booking, NotificationMessages.Message message) {
        if (booking.getCustomer() == null || booking.getCustomer().getAccount() == null) {
            return;
        }
        notificationService.notify(
                booking.getCustomer().getAccount(),
                NotificationType.BOOKING_UPDATED,
                message,
                AppLinks.booking(booking.getId()),
                booking.getId());
    }

    @Override
    public BookingResponse completeBooking(Long id) {
        Booking booking =
                bookingRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        requireBookingEditor(booking);
        requireBranchSide("xác nhận hay hoàn tất đơn");
        if (booking.getBookingStatus().equals(BookingStatus.CANCELED)) {
            throw invalidBooking("Đơn đã huỷ.");
        } else if (booking.getBookingStatus().equals(BookingStatus.COMPLETED)) {
            throw invalidBooking("Đơn đã hoàn tất.");
        } else {
            booking.setBookingStatus(BookingStatus.COMPLETED);
        }

        bookingRepository.saveAndFlush(booking);

        return convertToBookingResponse(booking);
    }

    @Override
    @Transactional
    public BookingResponse updatePaymentStatus(Long bookingId, PaymentStatus paymentStatus) {
        Booking booking = bookingRepository
                .findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found id=" + bookingId));
        requireBookingEditor(booking);
        checkGuestPaymentStatus(accessGuard.currentAccount(), booking.getPaymentStatus(), paymentStatus);

        booking.setPaidAt(paidAtAfter(
                booking.getPaymentStatus(), paymentStatus, booking.getPaidAt(), java.time.LocalDateTime.now()));
        booking.setPaymentStatus(paymentStatus);

        bookingRepository.saveAndFlush(booking);

        return convertToBookingResponse(booking);
    }

    @Override
    @Transactional
    public BookingResponse changePaymentMethod(Long bookingId, String paymentMethod) {
        PaymentMethod method = parsePaymentMethod(paymentMethod);
        Booking booking = bookingRepository
                .findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found id=" + bookingId));
        requireBookingEditor(booking);

        if (booking.getPaymentStatus() == PaymentStatus.PAID) {
            throw new AppException(
                    ErrorCode.PAYMENT_METHOD_LOCKED, "Đơn đã thanh toán nên không đổi được phương thức thanh toán.");
        }
        if (booking.getBookingStatus() == BookingStatus.COMPLETED
                || booking.getBookingStatus() == BookingStatus.CANCELED) {
            throw new AppException(
                    ErrorCode.PAYMENT_METHOD_LOCKED,
                    "Đơn đã hoàn tất hoặc đã huỷ nên không đổi được phương thức thanh toán.");
        }

        // Same method again is a no-op: re-picking VNPay must not restart a running payment window.
        if (booking.getPaymentMethod() != method) {
            applyPaymentMethod(booking, method);
            bookingRepository.saveAndFlush(booking);
        }
        return convertToBookingResponse(booking);
    }

    @Override
    @Transactional
    public BookingResponse markPaidByVnPay(Long bookingId) {
        Booking booking = bookingRepository
                .findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found id=" + bookingId));
        requireBookingEditor(booking);

        // The guest may have switched to cash after opening the VNPay page; the money still came through VNPay.
        booking.setPaymentMethod(PaymentMethod.VN_PAY);
        booking.setPaymentStatus(PaymentStatus.PAID);
        booking.setPaidAt(LocalDateTime.now());

        bookingRepository.saveAndFlush(booking);
        return convertToBookingResponse(booking);
    }

    @Override
    @Transactional
    public void markExpiredPendingPaymentsAsFailed() {
        List<Booking> expiredBookings = bookingRepository.findByPaymentStatusAndPaymentExpireAtBefore(
                PaymentStatus.PENDING, java.time.LocalDateTime.now());

        for (Booking booking : expiredBookings) {
            booking.setPaymentStatus(PaymentStatus.FAILED);
        }

        bookingRepository.saveAll(expiredBookings);
    }

    /**
     * The AI receptionist's room booking: the conversation says which branch and which guest, the room numbers come
     * from what {@code find_available_rooms} offered, and the stay is checked again here because the model may be
     * working from an older answer. Paid at the hotel, PENDING until the branch confirms, and the branch team is
     * notified because nobody of theirs typed it in.
     */
    @Override
    @Transactional
    public PlacedBooking placeRoomsFromChat(
            Long conversationId, List<String> roomNumbers, LocalDate checkin, LocalDate checkout, String note) {
        Conversation conversation = conversationRepository
                .findById(conversationId)
                .orElseThrow(() -> new ResourceNotFoundException("Conversation not found id=" + conversationId));
        Hotel hotel = conversation.getHotel();
        Customer customer = conversation.getCustomer();
        requireOpenForGuests(hotel);
        if (customer == null) {
            throw invalidBooking("Khách chưa có hồ sơ nên chưa đặt phòng được.");
        }
        LocalDate today = LocalDate.now(CHAT_ZONE);
        if (checkin == null || checkout == null || !checkout.isAfter(checkin)) {
            throw invalidBooking("Ngày trả phòng phải sau ngày nhận phòng.");
        }
        if (checkin.isBefore(today)) {
            throw invalidBooking("Ngày nhận phòng đã qua.");
        }
        if (checkin.isAfter(today.plusDays(MAX_STAY_DAYS_AHEAD))) {
            throw invalidBooking("Chỉ đặt phòng trong vòng một năm tới.");
        }
        if (ChronoUnit.DAYS.between(checkin, checkout) > MAX_NIGHTS) {
            throw invalidBooking("Mỗi đơn đặt tối đa " + MAX_NIGHTS + " đêm.");
        }
        if (roomNumbers == null || roomNumbers.isEmpty()) {
            throw invalidBooking("Chưa chọn phòng nào.");
        }

        // The same stay asked for twice (the model repeating itself) returns the open booking, not a second one.
        List<Booking> open = bookingRepository.findOpenForStay(
                hotel.getId(), customer.getId(), checkin, checkout, OPEN_BOOKING_STATUSES);
        if (!open.isEmpty()) {
            return new PlacedBooking(convertToBookingResponse(open.getFirst()), false);
        }
        // Same cap as a booking placed in the app - the assistant books for the guest, so it counts the same way.
        if (bookingRepository.countByCustomer_IdAndBookingStatus(customer.getId(), BookingStatus.PENDING)
                >= MAX_OPEN_GUEST_BOOKINGS) {
            throw invalidBooking("Khách đang có " + MAX_OPEN_GUEST_BOOKINGS
                    + " đơn chờ xác nhận - cơ sở cần xác nhận hoặc khách huỷ bớt trước khi đặt thêm.");
        }

        List<Room> branchRooms = roomRepository.findAllByHotel_Id(hotel.getId());
        roomRepository.lockForBooking(branchRooms.stream()
                .filter(candidate ->
                        roomNumbers.stream().anyMatch(n -> n.strip().equalsIgnoreCase(candidate.getRoomNumber())))
                .map(Room::getId)
                .toList());
        List<Room> rooms = new ArrayList<>();
        for (String number : roomNumbers.stream().map(String::strip).distinct().toList()) {
            Room room = roomRepository.findAllByHotel_Id(hotel.getId()).stream()
                    .filter(candidate -> candidate.getRoomNumber().equalsIgnoreCase(number))
                    .findFirst()
                    .orElseThrow(() -> invalidBooking("Cơ sở không có phòng số " + number + "."));
            if (room.getStatus() == RoomStatus.MAINTENANCE) {
                throw invalidBooking("Phòng " + number + " đang bảo trì.");
            }
            if (bookingRoomRepository.existsRoomBooked(room.getId(), checkin, checkout)) {
                throw invalidBooking("Phòng " + number + " đã có khách trong khoảng ngày này.");
            }
            rooms.add(room);
        }

        long nights = ChronoUnit.DAYS.between(checkin, checkout);
        // quote() treats a room with no price as 0 instead of failing with a NullPointerException.
        BigDecimal total = quote(rooms, List.of(), nights);

        Booking booking = Booking.builder()
                .checkinDate(checkin)
                .checkoutDate(checkout)
                .bookingStatus(BookingStatus.PENDING)
                .paymentMethod(PaymentMethod.CASH)
                .paymentStatus(PaymentStatus.UNPAID)
                .hotel(hotel)
                .customer(customer)
                .totalAmount(total)
                .note(chatNote(note))
                .bookingServices(new HashSet<>())
                .build();
        booking.setBookingRooms(rooms.stream()
                .map(room -> BookingRoom.builder().booking(booking).room(room).build())
                .collect(Collectors.toCollection(HashSet::new)));
        Booking saved = bookingRepository.save(booking);

        String numbers = rooms.stream().map(Room::getRoomNumber).collect(Collectors.joining(", "));
        notificationService.notifyAccounts(
                accessGuard.branchTeam(hotel),
                NotificationType.BOOKING_CREATED,
                NotificationMessages.bookingCreatedByAssistant(
                        saved.getId(),
                        customer.getFullName(),
                        numbers,
                        checkin.format(STAY_DAY),
                        checkout.format(STAY_DAY)),
                AppLinks.booking(saved.getId()),
                saved.getId());
        return new PlacedBooking(convertToBookingResponse(saved), true);
    }

    private static String chatNote(String note) {
        String own = note == null ? "" : note.strip();
        return own.isEmpty() ? CHAT_BOOKING_NOTE : CHAT_BOOKING_NOTE + " Ghi chú của khách: " + own;
    }

    /** Vietnamese, because the assistant reads the message back to the guest. */
    /** Every field of an update other than the note - the part a guest may not set on their own booking. */
    /**
     * New dates, rooms or services from the edit screen. The mapper never touched the rooms and services, so the app's
     * edit screen saved a new total for rooms the booking did not have, and new dates were never checked against the
     * other bookings of those rooms.
     */
    private void applyStayChange(Booking entity, BookingUpdateRequest req) {
        boolean roomsChange =
                req.getBookingRooms() != null && !req.getBookingRooms().equals(roomIdsOf(entity));
        boolean servicesChange =
                req.getBookingServices() != null && !req.getBookingServices().equals(serviceIdsOf(entity));
        LocalDate checkin = req.getCheckinDate() != null ? req.getCheckinDate() : entity.getCheckinDate();
        LocalDate checkout = req.getCheckoutDate() != null ? req.getCheckoutDate() : entity.getCheckoutDate();
        boolean stayMoves =
                roomsChange || !checkin.equals(entity.getCheckinDate()) || !checkout.equals(entity.getCheckoutDate());
        if (!stayMoves && !servicesChange) {
            return;
        }
        if (stayMoves) {
            // The package's rooms follow the tour order, like cancelling does.
            tourBookingRepository
                    .findFirstByBooking_IdAndStatusIn(
                            entity.getId(), EnumSet.of(TourBookingStatus.PENDING, TourBookingStatus.CONFIRMED))
                    .ifPresent(tour -> {
                        throw new AppException(
                                ErrorCode.TOUR_BOOKING_INVALID,
                                "Phòng này thuộc đơn tour #" + tour.getId() + ". Đổi ngày hay phòng ở đơn tour.");
                    });
            if (!checkout.isAfter(checkin)) {
                throw invalidBooking("Ngày trả phòng phải sau ngày nhận phòng.");
            }
            List<Room> rooms = roomsChange
                    ? roomsOf(entity.getHotel(), req.getBookingRooms())
                    : entity.getBookingRooms().stream()
                            .map(BookingRoom::getRoom)
                            .toList();
            if (rooms.isEmpty()) {
                throw invalidBooking("Chọn ít nhất một phòng.");
            }
            roomRepository.lockForBooking(rooms.stream().map(Room::getId).toList());
            for (Room room : rooms) {
                if (bookingRoomRepository.existsRoomBookedByOthers(room.getId(), checkin, checkout, entity.getId())) {
                    throw invalidBooking("Phòng " + room.getRoomNumber() + " đã có đơn khác trong những ngày này.");
                }
            }
            if (roomsChange) {
                Set<Long> wanted = rooms.stream().map(Room::getId).collect(Collectors.toSet());
                entity.getBookingRooms()
                        .removeIf(line -> !wanted.contains(line.getRoom().getId()));
                Set<Long> kept = roomIdsOf(entity);
                rooms.stream().filter(room -> !kept.contains(room.getId())).forEach(room -> entity.getBookingRooms()
                        .add(BookingRoom.builder().booking(entity).room(room).build()));
            }
        }
        if (servicesChange) {
            List<com.vanmo.booking_app_be.entity.Service> services =
                    servicesOf(entity.getHotel(), req.getBookingServices());
            Set<Long> wanted = services.stream()
                    .map(com.vanmo.booking_app_be.entity.Service::getId)
                    .collect(Collectors.toSet());
            entity.getBookingServices()
                    .removeIf(line -> !wanted.contains(line.getService().getId()));
            Set<Long> kept = serviceIdsOf(entity);
            services.stream()
                    .filter(service -> !kept.contains(service.getId()))
                    .forEach(service -> entity.getBookingServices()
                            .add(com.vanmo.booking_app_be.entity.BookingService.builder()
                                    .booking(entity)
                                    .service(service)
                                    .quantity(1)
                                    .total(service.getUnitPrice() == null ? BigDecimal.ZERO : service.getUnitPrice())
                                    .build()));
        }
        // The edit screen sends the total it priced; a request that changed the stay and sent none would otherwise
        // keep the old stay's total.
        if (req.getTotalAmount() == null) {
            entity.setTotalAmount(quote(
                    entity.getBookingRooms().stream().map(BookingRoom::getRoom).toList(),
                    entity.getBookingServices().stream()
                            .map(com.vanmo.booking_app_be.entity.BookingService::getService)
                            .toList(),
                    ChronoUnit.DAYS.between(checkin, checkout)));
        }
    }

    private static Set<Long> roomIdsOf(Booking booking) {
        return booking.getBookingRooms() == null
                ? Set.of()
                : booking.getBookingRooms().stream()
                        .map(line -> line.getRoom().getId())
                        .collect(Collectors.toSet());
    }

    private static Set<Long> serviceIdsOf(Booking booking) {
        return booking.getBookingServices() == null
                ? Set.of()
                : booking.getBookingServices().stream()
                        .map(line -> line.getService().getId())
                        .collect(Collectors.toSet());
    }

    /** The request without its status, which the edit screen always sends back unchanged. */
    private static BookingUpdateRequest withoutStatus(BookingUpdateRequest req) {
        BookingUpdateRequest copy = new BookingUpdateRequest();
        copy.setCheckinDate(req.getCheckinDate());
        copy.setCheckoutDate(req.getCheckoutDate());
        copy.setPaymentMethod(req.getPaymentMethod());
        copy.setHotelId(req.getHotelId());
        copy.setCustomerId(req.getCustomerId());
        copy.setBookingRooms(req.getBookingRooms());
        copy.setBookingServices(req.getBookingServices());
        copy.setTotalAmount(req.getTotalAmount());
        return copy;
    }

    static boolean changesMoreThanTheNote(BookingUpdateRequest req) {
        return req.getCheckinDate() != null
                || req.getCheckoutDate() != null
                || req.getBookingStatus() != null
                || req.getPaymentMethod() != null
                || req.getHotelId() != null
                || req.getCustomerId() != null
                || req.getBookingRooms() != null
                || req.getBookingServices() != null
                || req.getTotalAmount() != null;
    }

    /** List price of a stay: each room's price per night, plus each service once. A missing price counts as 0. */
    static BigDecimal quote(List<Room> rooms, List<com.vanmo.booking_app_be.entity.Service> services, long nights) {
        BigDecimal roomPart = rooms.stream()
                .map(r -> r.getPrice() == null ? BigDecimal.ZERO : r.getPrice())
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .multiply(BigDecimal.valueOf(nights));
        BigDecimal servicePart = services.stream()
                .map(s -> s.getUnitPrice() == null ? BigDecimal.ZERO : s.getUnitPrice())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return roomPart.add(servicePart);
    }

    private List<Room> roomsOf(Hotel hotel, java.util.Collection<Long> roomIds) {
        if (roomIds == null || roomIds.isEmpty()) {
            throw invalidBooking("Chọn ít nhất một phòng.");
        }
        List<Room> rooms = new ArrayList<>();
        for (Long roomId : roomIds) {
            Room room = roomRepository
                    .findById(roomId)
                    .filter(r -> r.getHotel() != null && r.getHotel().getId().equals(hotel.getId()))
                    .orElseThrow(() -> invalidBooking("Cơ sở không có phòng mã " + roomId + "."));
            if (room.getStatus() == RoomStatus.MAINTENANCE) {
                throw invalidBooking("Phòng " + room.getRoomNumber() + " đang bảo trì.");
            }
            rooms.add(room);
        }
        return rooms;
    }

    private List<com.vanmo.booking_app_be.entity.Service> servicesOf(
            Hotel hotel, java.util.Collection<Long> serviceIds) {
        List<com.vanmo.booking_app_be.entity.Service> services = new ArrayList<>();
        if (serviceIds == null) {
            return services;
        }
        for (Long serviceId : serviceIds) {
            services.add(serviceRepository
                    .findById(serviceId)
                    .filter(s -> s.getHotel() != null && s.getHotel().getId().equals(hotel.getId()))
                    .orElseThrow(() -> invalidBooking("Cơ sở không có dịch vụ mã " + serviceId + ".")));
        }
        return services;
    }

    /**
     * Confirming and completing are the branch's decisions. requireBookingEditor lets a guest through for their own
     * booking (they may cancel it), so on its own it let a guest confirm their booking, or mark it COMPLETED and
     * count it in revenue.
     */
    private void requireBranchSide(String what) {
        if (accessGuard.currentAccount().getRole() == Role.CUSTOMER) {
            throw new AppException(ErrorCode.UN_AUTHORIZED, "Chỉ cơ sở mới " + what + ".");
        }
    }

    private static AppException invalidBooking(String message) {
        return new AppException(ErrorCode.BAD_REQUEST, message);
    }

    @Override
    @Transactional
    public BookingResponse resetPendingPayment(Long bookingId) {
        Booking booking = bookingRepository
                .findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found id=" + bookingId));
        requireBookingEditor(booking);

        if (booking.getPaymentMethod() != PaymentMethod.VN_PAY) {
            throw new IllegalStateException("Đơn này không chọn thanh toán VNPay.");
        }

        if (booking.getPaymentStatus() == PaymentStatus.PAID) {
            throw new IllegalStateException("Đơn đã được thanh toán.");
        }

        if (booking.getBookingStatus() == BookingStatus.CANCELED) {
            throw new IllegalStateException("Đơn đã huỷ, không thanh toán lại được.");
        }

        if (booking.getBookingStatus() == BookingStatus.COMPLETED) {
            throw new IllegalStateException("Đơn đã hoàn tất, không thanh toán lại được.");
        }

        booking.setPaymentStatus(PaymentStatus.PENDING);
        booking.setPaymentExpireAt(java.time.LocalDateTime.now().plusMinutes(15));
        booking.setPaidAt(null);

        bookingRepository.saveAndFlush(booking);
        return convertToBookingResponse(booking);
    }

    private void requireBookingAccess(Booking booking) {
        Account caller = accessGuard.currentAccount();
        if (caller.getRole() == Role.CUSTOMER) {
            if (booking.getCustomer() == null
                    || booking.getCustomer().getAccount() == null
                    || !booking.getCustomer().getAccount().getId().equals(caller.getId())) {
                throw new AppException(ErrorCode.UN_AUTHORIZED);
            }
            return;
        }
        accessGuard.requireBranchStaffOrAbove(booking.getHotel().getId());
    }

    /** {@link #requireBookingAccess} for writes: the booking's own customer or the branch team, not the read-only admin. */
    private void requireBookingEditor(Booking booking) {
        if (accessGuard.currentAccount().getRole() == Role.CUSTOMER) {
            requireBookingAccess(booking);
            return;
        }
        accessGuard.requireBranchEditor(booking.getHotel().getId());
    }

    /**
     * The payment state that goes with a method: VNPay holds the booking 15 minutes for the online payment, cash and
     * bank transfer are settled at the hotel, so they wait unpaid with no deadline.
     */
    private static void applyPaymentMethod(Booking booking, PaymentMethod method) {
        booking.setPaymentMethod(method);
        booking.setPaidAt(null);
        if (method == PaymentMethod.VN_PAY) {
            booking.setPaymentStatus(PaymentStatus.PENDING);
            booking.setPaymentExpireAt(LocalDateTime.now().plusMinutes(15));
        } else {
            booking.setPaymentStatus(PaymentStatus.UNPAID);
            booking.setPaymentExpireAt(null);
        }
    }

    private static PaymentMethod parsePaymentMethod(String raw) {
        try {
            return PaymentMethod.valueOf(raw.trim());
        } catch (IllegalArgumentException e) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Phương thức thanh toán không hợp lệ: " + raw);
        }
    }

    BookingResponse convertToBookingResponse(Booking booking) {
        BookingResponse bookingResponse = bookingMapper.toResponse(booking);

        List<BookingRoomResponse> bookingRoomResponses = booking.getBookingRooms().stream()
                .map(this::convertToBookingRoomResponse)
                .toList();

        List<BookingServiceResponse> bookingServiceResponses = booking.getBookingServices().stream()
                .map(this::convertToBookingServiceResponse)
                .toList();

        bookingResponse.setBookingRooms(bookingRoomResponses);
        bookingResponse.setBookingServices(bookingServiceResponses);

        return bookingResponse;
    }

    BookingRoomResponse convertToBookingRoomResponse(BookingRoom bookingRoom) {
        BookingRoomResponse bookingRoomResponse = bookingRoomMapper.toResponse(bookingRoom);
        RoomInfoResponse roomInfoResponse = roomMapper.toInfoResponse(bookingRoom.getRoom());
        bookingRoomResponse.setRoomInfo(roomInfoResponse);

        return bookingRoomResponse;
    }

    BookingServiceResponse convertToBookingServiceResponse(
            com.vanmo.booking_app_be.entity.BookingService bookingService) {
        BookingServiceResponse bookingServiceResponse = bookingServiceMapper.toResponse(bookingService);
        ServiceInfoResponse serviceInfoResponse = serviceMapper.toInfoResponse(bookingService.getService());
        bookingServiceResponse.setServiceInfo(serviceInfoResponse);
        return bookingServiceResponse;
    }

    /**
     * A cash booking waits unpaid with no deadline and blocks its rooms until the branch cancels it, so with no limit
     * one guest account could hold a room for years. Same limits as a booking placed by the chat assistant; the front
     * desk is not limited, it can see what it is agreeing to.
     */
    /**
     * A branch the owner switched off ("tạm ngừng nhận đặt phòng" on its page and in the assistant's fact sheet) still
     * took guests' bookings - the app, the chat assistant and tour packages never looked. The front desk may still book.
     */
    static void requireOpenForGuests(Hotel hotel) {
        if (!hotel.isActive()) {
            throw invalidBooking("Cơ sở " + hotel.getName() + " đang tạm ngừng nhận đặt phòng.");
        }
    }

    /**
     * PUT /bookings/{id}/payment-status let a guest mark their own booking PAID - money nobody received, counted by
     * the collections report. A guest's session only ever reaches this through the VNPay callback, which records a
     * failed or abandoned attempt; PAID comes from {@code markPaidByVnPay} after the signed amount check, or from
     * the front desk.
     */
    static void checkGuestPaymentStatus(Account caller, PaymentStatus current, PaymentStatus wanted) {
        if (caller.getRole() != Role.CUSTOMER) {
            return;
        }
        if (wanted == PaymentStatus.PAID || current == PaymentStatus.PAID) {
            throw new AppException(ErrorCode.UN_AUTHORIZED, "Trạng thái thanh toán do cơ sở hoặc VNPay ghi nhận.");
        }
    }

    static void checkGuestStay(LocalDate checkin, LocalDate checkout, LocalDate today) {
        if (ChronoUnit.DAYS.between(checkin, checkout) > MAX_NIGHTS) {
            throw invalidBooking("Mỗi đơn đặt tối đa " + MAX_NIGHTS + " đêm - ở dài hơn, hãy liên hệ cơ sở.");
        }
        if (checkin.isAfter(today.plusDays(MAX_STAY_DAYS_AHEAD))) {
            throw invalidBooking("Chỉ đặt trước được tối đa " + MAX_STAY_DAYS_AHEAD + " ngày.");
        }
    }
}
