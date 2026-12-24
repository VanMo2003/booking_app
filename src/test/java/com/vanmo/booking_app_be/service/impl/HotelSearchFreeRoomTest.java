package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.entity.Room;
import com.vanmo.booking_app_be.entity.enums.RoomStatus;

/** Searching branches by date counted a room under maintenance as free. */
class HotelSearchFreeRoomTest {

    private static Room room(long id, RoomStatus status) {
        Room room = new Room();
        room.setId(id);
        room.setStatus(status);
        return room;
    }

    @Test
    void aRoomUnderMaintenanceIsNotFree() {
        assertThat(HotelServiceImpl.hasFreeRoom(List.of(room(1, RoomStatus.MAINTENANCE)), Set.of()))
                .isFalse();
    }

    @Test
    void aBookedRoomIsNotFreeAndAnUnbookedOneIs() {
        List<Room> rooms = List.of(room(1, RoomStatus.AVAILABLE), room(2, RoomStatus.AVAILABLE));

        assertThat(HotelServiceImpl.hasFreeRoom(rooms, Set.of(1L, 2L))).isFalse();
        assertThat(HotelServiceImpl.hasFreeRoom(rooms, Set.of(1L))).isTrue();
        assertThat(HotelServiceImpl.hasFreeRoom(List.of(), Set.of())).isFalse();
    }

    @Test
    void aManagerOfAnotherChainIsNotGivenTheBranch() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> HotelServiceImpl.checkManagerFree(true))
                .isInstanceOf(com.vanmo.booking_app_be.exception.AppException.class);
        org.assertj.core.api.Assertions.assertThatCode(() -> HotelServiceImpl.checkManagerFree(false))
                .doesNotThrowAnyException();
    }
}
