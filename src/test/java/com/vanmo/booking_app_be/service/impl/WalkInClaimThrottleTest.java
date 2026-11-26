package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.Customer;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;
import com.vanmo.booking_app_be.exception.ResourceNotFoundException;
import com.vanmo.booking_app_be.mapper.CustomerMapper;
import com.vanmo.booking_app_be.repository.AccountRepository;
import com.vanmo.booking_app_be.repository.BookingRepository;
import com.vanmo.booking_app_be.repository.CustomerRepository;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.security.RequestRateLimiter;

/** Someone who knows a guest's phone number could guess the name given at the desk as often as they liked. */
class WalkInClaimThrottleTest {

    @Test
    void wrongNamesAreLimitedPerAccount() {
        CustomerRepository customers = mock(CustomerRepository.class);
        AccessGuard guard = mock(AccessGuard.class);
        CustomerServiceImpl service = new CustomerServiceImpl(
                customers,
                mock(AccountRepository.class),
                mock(BookingRepository.class),
                mock(CustomerMapper.class),
                guard,
                new RequestRateLimiter());
        when(guard.currentAccount())
                .thenReturn(Account.builder().id("g").role(Role.CUSTOMER).build());
        when(customers.findAllByPhoneNumberAndAccountIsNull("0912345678"))
                .thenReturn(List.of(
                        Customer.builder().id(7L).fullName("Nguyễn Văn An").build()));

        for (int i = 0; i < CustomerServiceImpl.FAILED_CLAIMS_PER_HOUR; i++) {
            assertThatThrownBy(() -> service.linkByPhone("0912345678", "Ai Do"))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
        assertThatThrownBy(() -> service.linkByPhone("0912345678", "Ai Do"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.TOO_MANY_REQUESTS);
    }
}
