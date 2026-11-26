package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.vanmo.booking_app_be.dto.request.RoomUpdateRequest;
import com.vanmo.booking_app_be.entity.Hotel;
import com.vanmo.booking_app_be.entity.Room;
import com.vanmo.booking_app_be.entity.RoomType;
import com.vanmo.booking_app_be.mapper.AmenityMapper;
import com.vanmo.booking_app_be.mapper.RoomMapper;
import com.vanmo.booking_app_be.repository.BookingRoomRepository;
import com.vanmo.booking_app_be.repository.HotelRepository;
import com.vanmo.booking_app_be.repository.RoomAmenityRepository;
import com.vanmo.booking_app_be.repository.RoomImageRepository;
import com.vanmo.booking_app_be.repository.RoomRepository;
import com.vanmo.booking_app_be.repository.RoomTypeRepository;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.FileStorageService;

/** The chat assistant books rooms by number, so a branch must not end up with two rooms "101". */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RoomNumberUniqueTest {

    @Mock
    RoomRepository roomRepository;

    @Mock
    HotelRepository hotelRepository;

    @Mock
    RoomTypeRepository roomTypeRepository;

    @Mock
    RoomMapper roomMapper;

    @Mock
    RoomAmenityRepository roomAmenityRepository;

    @Mock
    AmenityMapper amenityMapper;

    @Mock
    FileStorageService fileStorageService;

    @Mock
    RoomImageRepository roomImageRepository;

    @Mock
    BookingRoomRepository bookingRoomRepository;

    @Mock
    AccessGuard accessGuard;

    @InjectMocks
    RoomServiceImpl service;

    @Test
    void renamingOntoAnotherRoomsNumberIsRefused() {
        Hotel hotel = Hotel.builder().id(1L).build();
        Room room = Room.builder().id(5L).hotel(hotel).roomNumber("102").build();
        when(roomRepository.findById(5L)).thenReturn(Optional.of(room));
        when(roomTypeRepository.findById(2L))
                .thenReturn(Optional.of(RoomType.builder().id(2L).build()));
        when(roomRepository.existsByHotelAndRoomNumber(hotel, "101")).thenReturn(true);

        RoomUpdateRequest req = new RoomUpdateRequest();
        req.setRoomNumber("101");
        req.setRoomTypeId(2L);
        req.setPrice(new BigDecimal("500000"));
        req.setCapacity(2);

        assertThatThrownBy(() -> service.update(5L, req)).isInstanceOf(IllegalArgumentException.class);
        verify(roomRepository, never()).save(any());
    }

    @Test
    void aDatesStatusIsWorkedOutWithoutTouchingTheRoom() {
        org.assertj.core.api.Assertions.assertThat(
                        RoomServiceImpl.statusOn(com.vanmo.booking_app_be.entity.enums.RoomStatus.MAINTENANCE, true))
                .isEqualTo(com.vanmo.booking_app_be.entity.enums.RoomStatus.MAINTENANCE);
        org.assertj.core.api.Assertions.assertThat(
                        RoomServiceImpl.statusOn(com.vanmo.booking_app_be.entity.enums.RoomStatus.AVAILABLE, true))
                .isEqualTo(com.vanmo.booking_app_be.entity.enums.RoomStatus.BOOKED);
        org.assertj.core.api.Assertions.assertThat(
                        RoomServiceImpl.statusOn(com.vanmo.booking_app_be.entity.enums.RoomStatus.BOOKED, false))
                .isEqualTo(com.vanmo.booking_app_be.entity.enums.RoomStatus.AVAILABLE);
    }

    @Test
    void aSearchNeedsACheckoutAfterTheCheckin() {
        java.time.LocalDate day = java.time.LocalDate.of(2026, 12, 1);
        assertThatThrownBy(() -> RoomServiceImpl.requireStay(day, day)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RoomServiceImpl.requireStay(day, day.minusDays(2)))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatCode(() -> RoomServiceImpl.requireStay(day, day.plusDays(2)))
                .doesNotThrowAnyException();
    }
}
