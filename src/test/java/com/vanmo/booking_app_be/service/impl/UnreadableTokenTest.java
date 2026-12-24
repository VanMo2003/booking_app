package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import com.vanmo.booking_app_be.dto.request.IntrospectRequest;
import com.vanmo.booking_app_be.dto.request.RefreshTokenRequest;
import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.mapper.CustomerMapper;
import com.vanmo.booking_app_be.mapper.EmployeeMapper;
import com.vanmo.booking_app_be.mapper.HotelChainMapper;
import com.vanmo.booking_app_be.mapper.HotelMapper;
import com.vanmo.booking_app_be.repository.AccountRepository;
import com.vanmo.booking_app_be.repository.CustomerRepository;
import com.vanmo.booking_app_be.repository.EmployeeRepository;
import com.vanmo.booking_app_be.repository.HotelChainRepository;
import com.vanmo.booking_app_be.repository.HotelRepository;
import com.vanmo.booking_app_be.repository.InvalidatedRepository;

/** A missing or garbage token was a NullPointerException / ParseException - a 500 - instead of "not valid". */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UnreadableTokenTest {

    @Mock
    AccountRepository accountRepository;

    @Mock
    InvalidatedRepository invalidatedRepository;

    @Mock
    HotelRepository hotelRepository;

    @Mock
    HotelChainRepository hotelChainRepository;

    @Mock
    CustomerRepository customerRepository;

    @Mock
    EmployeeRepository employeeRepository;

    @Mock
    HotelChainMapper hotelChainMapper;

    @Mock
    HotelMapper hotelMapper;

    @Mock
    CustomerMapper customerMapper;

    @Mock
    EmployeeMapper employeeMapper;

    @InjectMocks
    AuthenticationServiceImpl service;

    @BeforeEach
    void key() {
        ReflectionTestUtils.setField(service, "SIGNER_KEY", "k".repeat(64));
    }

    @Test
    void anUnreadableTokenIsSimplyNotValid() throws Exception {
        for (String token : new String[] {null, "", "not-a-jwt", "a.b.c"}) {
            assertThat(service.introspect(new IntrospectRequest(token)).isValid())
                    .as(String.valueOf(token))
                    .isFalse();
        }
    }

    @Test
    void refreshingWithGarbageIsUnauthenticated() {
        assertThatThrownBy(() -> service.refreshToken(new RefreshTokenRequest("garbage")))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> service.refreshToken(new RefreshTokenRequest(null)))
                .isInstanceOf(AppException.class);
    }
}
