package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.vanmo.booking_app_be.controller.PaymentController;
import com.vanmo.booking_app_be.dto.request.BookingCreateRequest;
import com.vanmo.booking_app_be.dto.request.BookingUpdateRequest;
import com.vanmo.booking_app_be.dto.response.BookingRoomResponse;
import com.vanmo.booking_app_be.dto.response.BookingServiceResponse;
import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.Booking;
import com.vanmo.booking_app_be.entity.BookingRoom;
import com.vanmo.booking_app_be.entity.Customer;
import com.vanmo.booking_app_be.entity.Hotel;
import com.vanmo.booking_app_be.entity.Room;
import com.vanmo.booking_app_be.entity.enums.BookingStatus;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.entity.enums.RoomStatus;
import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;
import com.vanmo.booking_app_be.mapper.BookingMapper;
import com.vanmo.booking_app_be.mapper.BookingMapperImpl;
import com.vanmo.booking_app_be.mapper.BookingRoomMapper;
import com.vanmo.booking_app_be.mapper.BookingServiceMapper;
import com.vanmo.booking_app_be.mapper.RoomMapper;
import com.vanmo.booking_app_be.mapper.ServiceMapper;
import com.vanmo.booking_app_be.repository.BookingRepository;
import com.vanmo.booking_app_be.repository.BookingRoomRepository;
import com.vanmo.booking_app_be.repository.ConversationRepository;
import com.vanmo.booking_app_be.repository.CustomerRepository;
import com.vanmo.booking_app_be.repository.HotelRepository;
import com.vanmo.booking_app_be.repository.RoomRepository;
import com.vanmo.booking_app_be.repository.ServiceRepository;
import com.vanmo.booking_app_be.repository.TourBookingRepository;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.NotificationService;

/**
 * POST /bookings took the price and the status from the request, and PUT /bookings/{id}, /confirm and /complete let a
 * guest act on their own booking like the branch. The real generated BookingMapper is used: it is what copied those
 * fields onto the booking.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BookingTamperingTest {

    private static final LocalDate IN = LocalDate.of(2026, 12, 20);
    private static final LocalDate OUT = IN.plusDays(2);

    @Mock
    BookingRepository bookingRepository;

    @Mock
    BookingRoomServiceImpl bookingRoomServiceImpl;

    @Mock
    BookingServiceServiceImpl bookingServiceServiceImpl;

    @Spy
    BookingMapper bookingMapper = new BookingMapperImpl();

    @Mock
    HotelRepository hotelRepository;

    @Mock
    CustomerRepository customerRepository;

    @Mock
    RoomRepository roomRepository;

    @Mock
    ServiceRepository serviceRepository;

    @Mock
    BookingRoomMapper bookingRoomMapper;

    @Mock
    BookingServiceMapper bookingServiceMapper;

    @Mock
    BookingRoomRepository bookingRoomRepository;

    @Mock
    AccessGuard accessGuard;

    @Mock
    RoomMapper roomMapper;

    @Mock
    ServiceMapper serviceMapper;

    @Mock
    TourBookingRepository tourBookingRepository;

    @Mock
    NotificationService notificationService;

    @Mock
    ConversationRepository conversationRepository;

    @InjectMocks
    BookingServiceImpl service;

    private final Hotel hotel = Hotel.builder().id(6L).active(true).build();
    private final Hotel otherHotel = Hotel.builder().id(9L).build();
    private final Account guestAccount = Account.builder()
            .id("acc-guest")
            .username("guest")
            .role(Role.CUSTOMER)
            .build();
    private final Account staffAccount =
            Account.builder().id("acc-staff").username("staff").role(Role.STAFF).build();
    private final Customer guest =
            Customer.builder().id(5L).account(guestAccount).build();

    private Room room(long id, Hotel at, String price, RoomStatus status) {
        return Room.builder()
                .id(id)
                .hotel(at)
                .roomNumber("R" + id)
                .price(new BigDecimal(price))
                .status(status)
                .build();
    }

    @BeforeEach
    void setUp() {
        when(hotelRepository.findById(6L)).thenReturn(Optional.of(hotel));
        when(customerRepository.findById(5L)).thenReturn(Optional.of(guest));
        when(bookingRoomRepository.existsRoomBooked(anyLong(), any(), any())).thenReturn(false);
        when(roomRepository.findById(101L)).thenReturn(Optional.of(room(101, hotel, "500000", RoomStatus.AVAILABLE)));
        when(roomRepository.findById(102L)).thenReturn(Optional.of(room(102, hotel, "300000", RoomStatus.MAINTENANCE)));
        when(roomRepository.findById(901L))
                .thenReturn(Optional.of(room(901, otherHotel, "100000", RoomStatus.AVAILABLE)));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> inv.getArgument(0));
        when(bookingRoomServiceImpl.createBookingRoom(any())).thenAnswer(inv -> new BookingRoom());
        when(bookingRoomMapper.toResponse(any())).thenReturn(new BookingRoomResponse());
        when(bookingServiceMapper.toResponse(any())).thenReturn(new BookingServiceResponse());
    }

    private BookingCreateRequest request(Long room, String status, String total) {
        return BookingCreateRequest.builder()
                .checkinDate(IN)
                .checkoutDate(OUT)
                .hotelId(6L)
                .customerId(5L)
                .rooms(Set.of(room))
                .services(Set.of())
                .paymentMethod("CASH")
                .bookingStatus(status)
                .totalAmount(total == null ? null : new BigDecimal(total))
                .build();
    }

    private Booking saved() {
        ArgumentCaptor<Booking> captor = ArgumentCaptor.forClass(Booking.class);
        org.mockito.Mockito.verify(bookingRepository).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void aGuestCannotSetTheirOwnPriceOrStatus() {
        when(accessGuard.currentAccount()).thenReturn(guestAccount);

        service.create(request(101L, "COMPLETED", "1"));

        Booking booking = saved();
        assertThat(booking.getBookingStatus()).isEqualTo(BookingStatus.PENDING);
        // 500 000 đ a night, two nights - not the 1 đ that was sent.
        assertThat(booking.getTotalAmount()).isEqualByComparingTo("1000000");
    }

    @Test
    void aRoomOfAnotherBranchIsRefused() {
        when(accessGuard.currentAccount()).thenReturn(guestAccount);

        assertThatThrownBy(() -> service.create(request(901L, null, null)))
                .isInstanceOf(AppException.class)
                .hasMessageContaining("Cơ sở không có phòng mã 901");
    }

    @Test
    void aRoomUnderMaintenanceIsRefused() {
        when(accessGuard.currentAccount()).thenReturn(guestAccount);

        assertThatThrownBy(() -> service.create(request(102L, null, null)))
                .isInstanceOf(AppException.class)
                .hasMessageContaining("đang bảo trì");
    }

    @Test
    void anUnknownRoomIsRefusedInsteadOfSavedAsAnEmptyLine() {
        when(accessGuard.currentAccount()).thenReturn(guestAccount);

        assertThatThrownBy(() -> service.create(request(777L, null, null)))
                .isInstanceOf(AppException.class)
                .hasMessageContaining("777");
    }

    @Test
    void theFrontDeskMayAgreeAPriceButNotCreateACompletedBooking() {
        when(accessGuard.currentAccount()).thenReturn(staffAccount);

        service.create(request(101L, "CONFIRMED", "900000"));
        Booking booking = saved();
        assertThat(booking.getBookingStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(booking.getTotalAmount()).isEqualByComparingTo("900000");

        assertThatThrownBy(() -> service.create(request(101L, "COMPLETED", null)))
                .isInstanceOf(AppException.class)
                .hasMessageContaining("chờ xác nhận hoặc đã xác nhận");
    }

    @Test
    void aGuestUpdatingAnythingButTheNoteIsRefused() {
        Booking own = Booking.builder()
                .id(30L)
                .hotel(hotel)
                .customer(guest)
                .bookingStatus(BookingStatus.PENDING)
                .totalAmount(new BigDecimal("1000000"))
                .build();
        when(bookingRepository.findById(30L)).thenReturn(Optional.of(own));
        when(accessGuard.currentAccount()).thenReturn(guestAccount);

        BookingUpdateRequest selfComplete = new BookingUpdateRequest();
        selfComplete.setBookingStatus("COMPLETED");
        selfComplete.setTotalAmount(BigDecimal.ONE);

        assertThatThrownBy(() -> service.update(30L, selfComplete))
                .isInstanceOfSatisfying(
                        AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.UN_AUTHORIZED));
        assertThat(own.getBookingStatus()).isEqualTo(BookingStatus.PENDING);
        assertThat(own.getTotalAmount()).isEqualByComparingTo("1000000");
    }

    @Test
    void onlyTheNoteCountsAsAGuestEdit() {
        BookingUpdateRequest note = new BookingUpdateRequest();
        note.setNote("Đến muộn khoảng 22h");
        BookingUpdateRequest dates = new BookingUpdateRequest();
        dates.setCheckoutDate(OUT.plusDays(3));

        assertThat(BookingServiceImpl.changesMoreThanTheNote(note)).isFalse();
        assertThat(BookingServiceImpl.changesMoreThanTheNote(dates)).isTrue();
    }

    @Test
    void aGuestCannotConfirmOrCompleteTheirOwnBooking() {
        Booking own = Booking.builder()
                .id(31L)
                .hotel(hotel)
                .customer(guest)
                .bookingStatus(BookingStatus.PENDING)
                .build();
        when(bookingRepository.findById(31L)).thenReturn(Optional.of(own));
        when(accessGuard.currentAccount()).thenReturn(guestAccount);

        assertThatThrownBy(() -> service.confirmBooking(31L)).hasMessageContaining("Chỉ cơ sở mới");
        assertThatThrownBy(() -> service.completeBooking(31L)).hasMessageContaining("Chỉ cơ sở mới");
        assertThat(own.getBookingStatus()).isEqualTo(BookingStatus.PENDING);
    }

    @Test
    void theQuoteIsRoomsTimesNightsPlusEachServiceOnce() {
        com.vanmo.booking_app_be.entity.Service breakfast = com.vanmo.booking_app_be.entity.Service.builder()
                .unitPrice(new BigDecimal("150000"))
                .build();

        assertThat(BookingServiceImpl.quote(
                        List.of(room(1, hotel, "500000", RoomStatus.AVAILABLE), room(2, hotel, "300000", null)),
                        List.of(breakfast),
                        3))
                .isEqualByComparingTo("2550000");
    }

    @Test
    void vnpayIsPaidInFullOnlyForTheExactTotal() {
        BigDecimal total = new BigDecimal("1000000");

        assertThat(PaymentController.paidInFull("100000000", total)).isTrue();
        // What the old flow allowed: a URL created for 1 000 đ, paid, then marked PAID.
        assertThat(PaymentController.paidInFull("100000", total)).isFalse();
        assertThat(PaymentController.paidInFull("not-a-number", total)).isFalse();
        assertThat(PaymentController.paidInFull(null, total)).isFalse();
        assertThat(PaymentServiceImpl.payableVnd(new BigDecimal("1000000.4"))).isEqualTo(1000000L);
    }

    @Test
    void theBranchSideSeesAGuestsStaysAtItsOwnBranchesOnly() {
        Booking here = Booking.builder()
                .id(1L)
                .hotel(hotel)
                .customer(guest)
                .bookingRooms(new java.util.HashSet<>())
                .bookingServices(new java.util.HashSet<>())
                .build();
        Booking elsewhere = Booking.builder()
                .id(2L)
                .hotel(otherHotel)
                .customer(guest)
                .bookingRooms(new java.util.HashSet<>())
                .bookingServices(new java.util.HashSet<>())
                .build();
        when(accessGuard.currentAccount()).thenReturn(staffAccount);
        when(bookingRepository.findAllByCustomer_Id(5L)).thenReturn(List.of(here, elsewhere));
        when(accessGuard.canSeeBranch(staffAccount, 6L)).thenReturn(true);
        when(accessGuard.canSeeBranch(staffAccount, 9L)).thenReturn(false);

        assertThat(service.getAllByCustomer(5L, "")).extracting("id").containsExactly(1L);

        // The guest themselves still sees everything they booked.
        when(accessGuard.currentAccount()).thenReturn(guestAccount);
        assertThat(service.getAllByCustomer(5L, "")).hasSize(2);
    }

    @Test
    void aGuestHoldsAtMostFiveUnconfirmedBookings() {
        when(accessGuard.currentAccount()).thenReturn(guestAccount);
        when(bookingRepository.countByCustomer_IdAndBookingStatus(5L, BookingStatus.PENDING))
                .thenReturn((long) BookingServiceImpl.MAX_OPEN_GUEST_BOOKINGS);

        assertThatThrownBy(() -> service.create(request(101L, null, null))).isInstanceOf(AppException.class);

        // The front desk is not counted against: it books for walk-ins all day.
        when(accessGuard.currentAccount()).thenReturn(staffAccount);
        service.create(request(101L, null, null));
    }

    private Booking stored(BookingStatus status) {
        Booking booking = Booking.builder()
                .id(77L)
                .hotel(hotel)
                .customer(guest)
                .bookingStatus(status)
                .bookingRooms(new java.util.HashSet<>())
                .bookingServices(new java.util.HashSet<>())
                .build();
        when(bookingRepository.findById(77L)).thenReturn(Optional.of(booking));
        when(tourBookingRepository.findFirstByBooking_IdAndStatusIn(any(), any()))
                .thenReturn(Optional.empty());
        return booking;
    }

    @Test
    void aCancelledBookingIsNotCancelledAgain() {
        when(accessGuard.currentAccount()).thenReturn(staffAccount);
        Booking booking = stored(BookingStatus.CANCELED);
        booking.setCanceledBy(com.vanmo.booking_app_be.entity.enums.ChatSide.CUSTOMER);

        assertThatThrownBy(() -> service.cancelBooking(77L))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
        // The guest's own cancellation stays on record as theirs.
        assertThat(booking.getCanceledBy()).isEqualTo(com.vanmo.booking_app_be.entity.enums.ChatSide.CUSTOMER);
    }

    @Test
    void aBookingInTheWrongStateIsA400NotA404() {
        when(accessGuard.currentAccount()).thenReturn(staffAccount);
        stored(BookingStatus.COMPLETED);
        assertThatThrownBy(() -> service.completeBooking(77L))
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
        assertThatThrownBy(() -> service.confirmBooking(77L))
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
    }

    private Booking editable() {
        Room r101 = room(101, hotel, "500000", RoomStatus.AVAILABLE);
        Booking booking = Booking.builder()
                .id(78L)
                .hotel(hotel)
                .customer(guest)
                .checkinDate(IN)
                .checkoutDate(OUT)
                .bookingStatus(BookingStatus.PENDING)
                .bookingRooms(new java.util.HashSet<>())
                .bookingServices(new java.util.HashSet<>())
                .build();
        booking.getBookingRooms()
                .add(BookingRoom.builder().id(1L).booking(booking).room(r101).build());
        when(bookingRepository.findById(78L)).thenReturn(Optional.of(booking));
        when(tourBookingRepository.findFirstByBooking_IdAndStatusIn(any(), any()))
                .thenReturn(Optional.empty());
        when(roomRepository.findById(103L)).thenReturn(Optional.of(room(103, hotel, "400000", RoomStatus.AVAILABLE)));
        return booking;
    }

    @Test
    void theStatusChangesOnlyThroughItsOwnButtons() {
        when(accessGuard.currentAccount()).thenReturn(staffAccount);
        editable();
        BookingUpdateRequest req = new BookingUpdateRequest();
        req.setBookingStatus("CANCELED");

        assertThatThrownBy(() -> service.update(78L, req)).isInstanceOf(AppException.class);

        // The edit screen sends the current status back: that is not a change.
        BookingUpdateRequest same = new BookingUpdateRequest();
        same.setBookingStatus("PENDING");
        same.setNote("Khach xin nhan phong som");
        service.update(78L, same);
    }

    @Test
    void newRoomsFromTheEditScreenAreReallyApplied() {
        when(accessGuard.currentAccount()).thenReturn(staffAccount);
        Booking booking = editable();
        BookingUpdateRequest req = new BookingUpdateRequest();
        req.setBookingRooms(Set.of(103L));

        service.update(78L, req);

        assertThat(booking.getBookingRooms())
                .extracting(line -> line.getRoom().getId())
                .containsExactly(103L);
    }

    @Test
    void newDatesAreCheckedAgainstTheOtherBookings() {
        when(accessGuard.currentAccount()).thenReturn(staffAccount);
        editable();
        when(bookingRoomRepository.existsRoomBookedByOthers(101L, IN, OUT.plusDays(1), 78L))
                .thenReturn(true);
        BookingUpdateRequest req = new BookingUpdateRequest();
        req.setCheckoutDate(OUT.plusDays(1));

        assertThatThrownBy(() -> service.update(78L, req)).isInstanceOf(AppException.class);
    }

    @Test
    void anotherBranchsRoomCannotBeEditedIn() {
        when(accessGuard.currentAccount()).thenReturn(staffAccount);
        editable();
        BookingUpdateRequest req = new BookingUpdateRequest();
        req.setBookingRooms(Set.of(901L));

        assertThatThrownBy(() -> service.update(78L, req)).isInstanceOf(AppException.class);
    }

    @Test
    void aSettledBookingTakesOnlyANote() {
        when(accessGuard.currentAccount()).thenReturn(staffAccount);
        Booking booking = editable();
        booking.setBookingStatus(BookingStatus.COMPLETED);
        BookingUpdateRequest req = new BookingUpdateRequest();
        req.setTotalAmount(new BigDecimal("1"));

        assertThatThrownBy(() -> service.update(78L, req)).isInstanceOf(AppException.class);
    }

    @Test
    void theRoomsAreLockedBeforeTheirAvailabilityIsChecked() {
        when(accessGuard.currentAccount()).thenReturn(guestAccount);

        service.create(request(101L, null, null));

        // Two requests for the same room used to both pass the check and both be saved.
        org.mockito.InOrder order = org.mockito.Mockito.inOrder(roomRepository, bookingRoomRepository);
        order.verify(roomRepository).lockForBooking(Set.of(101L));
        order.verify(bookingRoomRepository).existsRoomBooked(org.mockito.ArgumentMatchers.eq(101L), any(), any());
    }

    @Test
    void aChangedStayWithNoTotalIsPricedAgain() {
        when(accessGuard.currentAccount()).thenReturn(staffAccount);
        Booking booking = editable();
        booking.setTotalAmount(new BigDecimal("1000000"));
        BookingUpdateRequest req = new BookingUpdateRequest();
        req.setBookingRooms(Set.of(103L));

        service.update(78L, req);

        // Room 103 at 400 000 a night, two nights.
        assertThat(booking.getTotalAmount()).isEqualByComparingTo("800000");
    }

    @Test
    void aMissingPaymentMethodIsCashAndAnUnknownOneIsRefused() {
        when(accessGuard.currentAccount()).thenReturn(guestAccount);
        BookingCreateRequest none = request(101L, null, null);
        none.setPaymentMethod(null);
        service.create(none);
        assertThat(saved().getPaymentMethod()).isEqualTo(com.vanmo.booking_app_be.entity.enums.PaymentMethod.CASH);

        BookingCreateRequest odd = request(101L, null, null);
        odd.setPaymentMethod("BITCOIN");
        assertThatThrownBy(() -> service.create(odd)).isInstanceOf(AppException.class);
    }
}
