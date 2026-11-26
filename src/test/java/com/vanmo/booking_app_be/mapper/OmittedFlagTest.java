package com.vanmo.booking_app_be.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.dto.request.AmenityUpdateRequest;
import com.vanmo.booking_app_be.dto.request.HotelUpdateRequest;
import com.vanmo.booking_app_be.entity.Amenity;
import com.vanmo.booking_app_be.entity.Hotel;

/** A PUT that left out a boolean flag used to send false and switch the branch, or the amenity, off. */
class OmittedFlagTest {

    @Test
    void anOmittedActiveKeepsTheBranchOpen() {
        Hotel hotel = Hotel.builder().id(1L).name("A").active(true).build();
        HotelUpdateRequest req = new HotelUpdateRequest();
        req.setName("B");

        new HotelMapperImpl().updateEntity(hotel, req);

        assertThat(hotel.isActive()).isTrue();
        assertThat(hotel.getName()).isEqualTo("B");

        req.setActive(false);
        new HotelMapperImpl().updateEntity(hotel, req);
        assertThat(hotel.isActive()).isFalse();
    }

    @Test
    void anOmittedCommonKeepsTheAmenityShared() {
        Amenity amenity = Amenity.builder().id(1L).name("Wifi").common(true).build();
        AmenityUpdateRequest req = new AmenityUpdateRequest();
        req.setName("Wifi 5G");

        new AmenityMapperImpl().updateEntity(amenity, req);

        assertThat(amenity.isCommon()).isTrue();
    }
}
