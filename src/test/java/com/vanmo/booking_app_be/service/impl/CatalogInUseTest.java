package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** A room type or position still in use is refused with a reason, not the foreign key's 409 "duplicate data". */
class CatalogInUseTest {

    @Test
    void aRoomTypeOnSomeRoomsIsNotDeleted() {
        assertThatThrownBy(() -> RoomTypeServiceImpl.checkUnused(true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Loại phòng");
        assertThatCode(() -> RoomTypeServiceImpl.checkUnused(false)).doesNotThrowAnyException();
    }

    @Test
    void aPositionSomeoneHoldsIsNotDeleted() {
        assertThatThrownBy(() -> PositionServiceImpl.checkUnused(true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Chức vụ");
        assertThatCode(() -> PositionServiceImpl.checkUnused(false)).doesNotThrowAnyException();
    }

    @Test
    void aTourWithOpenOrdersIsNotDeleted() {
        assertThatThrownBy(() -> TourServiceImpl.checkNoOpenOrders(true)).isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> TourServiceImpl.checkNoOpenOrders(false)).doesNotThrowAnyException();
    }
}
