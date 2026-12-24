package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import com.vanmo.booking_app_be.dto.request.AccountCreateRequest;
import com.vanmo.booking_app_be.dto.request.AccountUpdateRequest;
import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;
import com.vanmo.booking_app_be.mapper.AccountMapperImpl;
import com.vanmo.booking_app_be.repository.AccountRepository;
import com.vanmo.booking_app_be.repository.DeviceTokenRepository;
import com.vanmo.booking_app_be.repository.EmployeeRepository;
import com.vanmo.booking_app_be.repository.HotelChainRepository;
import com.vanmo.booking_app_be.repository.HotelRepository;
import com.vanmo.booking_app_be.repository.NotificationRepository;
import com.vanmo.booking_app_be.security.AccessGuard;

/**
 * Locking an account (`PUT /accounts/{id}` with `status: false`) was stored and never read: the locked account kept
 * logging in, refreshing and calling everything. And every staff account was created with `status = false`, because
 * Lombok's builder ignores the DTO's `= true` - so the old column cannot be the lock.
 */
class AccountLockTest {

    private final AccountMapperImpl mapper = new AccountMapperImpl();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aNewAccountIsActiveHoweverItWasBuilt() {
        // What EmployeeServiceImpl does: no status on the builder.
        Account staff = mapper.toEntity(AccountCreateRequest.builder()
                .username("staff1")
                .password("x")
                .role(Role.STAFF.name())
                .build());

        assertThat(staff.isLockedOut()).isFalse();
        assertThat(mapper.toResponse(staff).isStatus()).isTrue();
    }

    @Test
    void anAccountFromBeforeTheColumnIsNotLocked() {
        Account legacy =
                Account.builder().id("s").role(Role.STAFF).status(false).build();
        assertThat(legacy.isLockedOut()).isFalse();
        assertThat(mapper.toResponse(legacy).isStatus()).isTrue();
    }

    @Test
    void anAdminLocksAndUnlocks() {
        AccountRepository accounts = mock(AccountRepository.class);
        AccessGuard guard = mock(AccessGuard.class);
        AccountServiceImpl service = new AccountServiceImpl(
                accounts,
                mock(NotificationRepository.class),
                mock(DeviceTokenRepository.class),
                mapper,
                new BCryptPasswordEncoder(4),
                guard,
                new com.vanmo.booking_app_be.security.RequestRateLimiter());
        Account admin = Account.builder().id("ad").role(Role.ADMIN).build();
        Account owner =
                Account.builder().id("o").username("o").role(Role.HOTEL_OWNER).build();
        when(guard.currentAccount()).thenReturn(admin);
        when(accounts.findById("o")).thenReturn(Optional.of(owner));
        when(accounts.findById("ad")).thenReturn(Optional.of(admin));
        when(accounts.save(any(Account.class))).thenAnswer(inv -> inv.getArgument(0));

        AccountUpdateRequest lock = new AccountUpdateRequest();
        lock.setStatus(false);
        assertThat(service.update("o", lock).isStatus()).isFalse();
        assertThat(owner.isLockedOut()).isTrue();

        AccountUpdateRequest unlock = new AccountUpdateRequest();
        unlock.setStatus(true);
        service.update("o", unlock);
        assertThat(owner.isLockedOut()).isFalse();

        // The only admin locking themselves out would leave nobody to unlock anyone.
        assertThatThrownBy(() -> service.update("ad", lock)).isInstanceOf(AppException.class);
    }

    @Test
    void aLockedAccountsTokenStopsWorking() {
        AccountRepository accounts = mock(AccountRepository.class);
        AccessGuard guard = new AccessGuard(
                accounts,
                mock(HotelRepository.class),
                mock(HotelChainRepository.class),
                mock(EmployeeRepository.class));
        Account locked = Account.builder()
                .id("c")
                .username("guest")
                .role(Role.CUSTOMER)
                .locked(true)
                .build();
        when(accounts.findByUsername("guest")).thenReturn(Optional.of(locked));
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(
                        "guest", null, AuthorityUtils.createAuthorityList("CUSTOMER")));

        assertThatThrownBy(guard::currentAccount)
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_LOCKED);
    }

    @Test
    void removingAStaffMemberLocksTheirLogin() {
        EmployeeRepository employees = mock(EmployeeRepository.class);
        AccountRepository accounts = mock(AccountRepository.class);
        com.vanmo.booking_app_be.repository.PayrollRepository payrolls =
                mock(com.vanmo.booking_app_be.repository.PayrollRepository.class);
        EmployeeServiceImpl service = new EmployeeServiceImpl(
                employees,
                mock(com.vanmo.booking_app_be.mapper.EmployeeMapper.class),
                accounts,
                mock(HotelRepository.class),
                mock(com.vanmo.booking_app_be.repository.PositionRepository.class),
                mock(com.vanmo.booking_app_be.service.AccountService.class),
                mock(AccountServiceImpl.class),
                mock(AccessGuard.class),
                payrolls);
        Account login =
                Account.builder().id("s").username("staff1").role(Role.STAFF).build();
        com.vanmo.booking_app_be.entity.Employee staff = com.vanmo.booking_app_be.entity.Employee.builder()
                .id(4L)
                .account(login)
                .hotel(com.vanmo.booking_app_be.entity.Hotel.builder().id(1L).build())
                .build();
        when(employees.findById(4L)).thenReturn(Optional.of(staff));

        service.delete(4L);

        assertThat(login.isLockedOut()).isTrue();
    }

    @Test
    void aPasswordChangeEndsTheSessionsFromBefore() {
        AccountRepository accounts = mock(AccountRepository.class);
        AccessGuard guard = new AccessGuard(
                accounts,
                mock(HotelRepository.class),
                mock(HotelChainRepository.class),
                mock(EmployeeRepository.class));
        java.time.Instant changed = java.time.Instant.parse("2026-11-25T10:00:00Z");
        Account me = Account.builder()
                .id("c")
                .username("guest")
                .role(Role.CUSTOMER)
                .credentialsChangedAt(java.util.Date.from(changed))
                .build();
        when(accounts.findByUsername("guest")).thenReturn(Optional.of(me));

        SecurityContextHolder.getContext().setAuthentication(jwtIssuedAt(changed.minusSeconds(60)));
        assertThatThrownBy(guard::currentAccount)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.UN_AUTHENTICATED);

        // Signed in again afterwards: works.
        SecurityContextHolder.getContext().setAuthentication(jwtIssuedAt(changed.plusSeconds(5)));
        assertThat(guard.currentAccount()).isSameAs(me);
    }

    @Test
    void changingThePasswordStampsTheTime() {
        AccountRepository accounts = mock(AccountRepository.class);
        AccessGuard guard = mock(AccessGuard.class);
        AccountServiceImpl service = new AccountServiceImpl(
                accounts,
                mock(NotificationRepository.class),
                mock(DeviceTokenRepository.class),
                mapper,
                new BCryptPasswordEncoder(4),
                guard,
                new com.vanmo.booking_app_be.security.RequestRateLimiter());
        Account me = Account.builder()
                .id("c")
                .username("guest_one")
                .password(new BCryptPasswordEncoder(4).encode("old-pass-1"))
                .role(Role.CUSTOMER)
                .build();
        when(guard.currentAccount()).thenReturn(me);
        when(accounts.findById("c")).thenReturn(Optional.of(me));
        when(accounts.save(any(Account.class))).thenAnswer(inv -> inv.getArgument(0));

        AccountUpdateRequest req = new AccountUpdateRequest();
        req.setPassword("a-much-better-one");
        req.setCurrentPassword("old-pass-1");
        service.update("c", req);

        assertThat(me.getCredentialsChangedAt()).isNotNull();
    }

    private static org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
            jwtIssuedAt(java.time.Instant issued) {
        org.springframework.security.oauth2.jwt.Jwt jwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue(
                        "t")
                .header("alg", "HS512")
                .subject("guest")
                .issuedAt(issued)
                .expiresAt(issued.plusSeconds(3600))
                .build();
        return new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(
                jwt, AuthorityUtils.createAuthorityList("CUSTOMER"), "guest");
    }

    @Test
    void theAdminAccountCannotBeDeleted() {
        AccountRepository accounts = mock(AccountRepository.class);
        AccessGuard guard = mock(AccessGuard.class);
        AccountServiceImpl service = new AccountServiceImpl(
                accounts,
                mock(NotificationRepository.class),
                mock(DeviceTokenRepository.class),
                mapper,
                new BCryptPasswordEncoder(4),
                guard,
                new com.vanmo.booking_app_be.security.RequestRateLimiter());
        when(accounts.findById("ad"))
                .thenReturn(
                        Optional.of(Account.builder().id("ad").role(Role.ADMIN).build()));

        assertThatThrownBy(() -> service.delete("ad")).isInstanceOf(AppException.class);
        org.mockito.Mockito.verify(accounts, org.mockito.Mockito.never()).delete(any());
    }

    @Test
    void someoneWithPayslipsIsNotDeleted() {
        EmployeeRepository employees = mock(EmployeeRepository.class);
        com.vanmo.booking_app_be.repository.PayrollRepository payrolls =
                mock(com.vanmo.booking_app_be.repository.PayrollRepository.class);
        EmployeeServiceImpl service = new EmployeeServiceImpl(
                employees,
                mock(com.vanmo.booking_app_be.mapper.EmployeeMapper.class),
                mock(AccountRepository.class),
                mock(HotelRepository.class),
                mock(com.vanmo.booking_app_be.repository.PositionRepository.class),
                mock(com.vanmo.booking_app_be.service.AccountService.class),
                mock(AccountServiceImpl.class),
                mock(AccessGuard.class),
                payrolls);
        when(employees.findById(4L))
                .thenReturn(Optional.of(com.vanmo.booking_app_be.entity.Employee.builder()
                        .id(4L)
                        .hotel(com.vanmo.booking_app_be.entity.Hotel.builder()
                                .id(1L)
                                .build())
                        .build()));
        when(payrolls.existsByEmployee_Id(4L)).thenReturn(true);

        assertThatThrownBy(() -> service.delete(4L)).isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verify(employees, org.mockito.Mockito.never()).delete(any());
    }

    @Test
    void anAccountStillInUseSaysWhatToRemoveFirst() {
        AccountRepository accounts = mock(AccountRepository.class);
        AccessGuard guard = mock(AccessGuard.class);
        AccountServiceImpl service = new AccountServiceImpl(
                accounts,
                mock(NotificationRepository.class),
                mock(DeviceTokenRepository.class),
                mapper,
                new BCryptPasswordEncoder(4),
                guard,
                new com.vanmo.booking_app_be.security.RequestRateLimiter());
        when(accounts.findById("c"))
                .thenReturn(Optional.of(
                        Account.builder().id("c").role(Role.CUSTOMER).build()));
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataIntegrityViolationException("fk"))
                .when(accounts)
                .flush();

        assertThatThrownBy(() -> service.delete("c"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("gỡ những mục đó trước");
    }
}
