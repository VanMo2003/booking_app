package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.dto.request.RoomAmenityUpdateRequest;
import com.vanmo.booking_app_be.entity.Amenity;
import com.vanmo.booking_app_be.entity.Hotel;
import com.vanmo.booking_app_be.entity.Room;
import com.vanmo.booking_app_be.entity.RoomAmenity;
import com.vanmo.booking_app_be.mapper.RoomAmenityMapperImpl;

class RoomAmenityBranchTest {

    private final Hotel a = Hotel.builder().id(1L).build();
    private final Hotel b = Hotel.builder().id(2L).build();

    @Test
    void aRoomTakesOnlyItsOwnBranchsAmenities() {
        Room room = Room.builder().id(10L).hotel(a).build();
        assertThatCode(() -> RoomAmenityServiceImpl.requireSameBranch(
                        room, Amenity.builder().id(1L).hotel(a).build()))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> RoomAmenityServiceImpl.requireSameBranch(
                        room, Amenity.builder().id(2L).hotel(b).build()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anUpdateCannotMoveTheLinkToAnotherRoom() {
        Room own = Room.builder().id(10L).hotel(a).build();
        RoomAmenity link = RoomAmenity.builder().id(5L).room(own).quantity(1).build();

        RoomAmenityUpdateRequest req = new RoomAmenityUpdateRequest();
        req.setRoom(Room.builder().id(99L).hotel(b).build());
        req.setQuantity(2);
        new RoomAmenityMapperImpl().updateEntity(link, req);

        assertThat(link.getRoom()).isSameAs(own);
        assertThat(link.getQuantity()).isEqualTo(2);
    }
}
