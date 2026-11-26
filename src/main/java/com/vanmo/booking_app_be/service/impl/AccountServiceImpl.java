package com.vanmo.booking_app_be.service.impl;

import jakarta.transaction.Transactional;

import org.springframework.data.domain.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.vanmo.booking_app_be.dto.request.AccountCreateRequest;
import com.vanmo.booking_app_be.dto.request.AccountUpdateRequest;
import com.vanmo.booking_app_be.dto.response.AccountResponse;
import com.vanmo.booking_app_be.dto.response.PageResponse;
import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;
import com.vanmo.booking_app_be.exception.ResourceNotFoundException;
import com.vanmo.booking_app_be.mapper.AccountMapper;
import com.vanmo.booking_app_be.repository.AccountRepository;
import com.vanmo.booking_app_be.repository.DeviceTokenRepository;
import com.vanmo.booking_app_be.repository.NotificationRepository;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.security.PasswordPolicy;
import com.vanmo.booking_app_be.service.AccountService;

import lombok.RequiredArgsConstructor;

@Service
@lombok.extern.slf4j.Slf4j
@RequiredArgsConstructor
public class AccountServiceImpl implements AccountService {

    private final AccountRepository accountRepository;
    private final NotificationRepository notificationRepository;
    private final DeviceTokenRepository deviceTokenRepository;
    private final AccountMapper accountMapper;
    private final PasswordEncoder passwordEncoder;
    private final AccessGuard accessGuard;
    private final com.vanmo.booking_app_be.security.RequestRateLimiter rateLimiter;

    @Override
    public AccountResponse create(AccountCreateRequest req) {
        Role requestedRole = Role.valueOf(req.getRole());
        // Owners sign themselves up (POST /owner-registrations) and wait for review; admins never mint accounts.
        switch (requestedRole) {
            case CUSTOMER -> {
                // self-signup, no authenticated caller required
            }
            case STAFF -> throw new AppException(
                    ErrorCode.BAD_REQUEST, "Staff accounts must be created via POST /employees");
            case HOTEL_OWNER -> throw new AppException(
                    ErrorCode.BAD_REQUEST, "Hotel owner accounts must register via POST /owner-registrations");
            case ADMIN -> throw new AppException(ErrorCode.UN_AUTHORIZED, "Không tạo được tài khoản quản trị.");
            case HOTEL_MANAGER -> accessGuard.requireApprovedOwner();
        }

        Account entity = createAccount(req);
        return accountMapper.toResponse(entity);
    }

    Account createAccount(AccountCreateRequest req) {
        checkUsername(req.getUsername());
        PasswordPolicy.require(req.getUsername(), req.getPassword());
        if (accountRepository.existsByUsername(req.getUsername())) {
            // Was a 404 "not found" for a name that very much exists.
            throw new IllegalArgumentException("Tên đăng nhập này đã có người dùng, hãy chọn tên khác.");
        }
        Account entity = accountMapper.toEntity(req);
        entity.setPassword(passwordEncoder.encode(req.getPassword()));
        return accountRepository.save(entity);
    }

    @Override
    public AccountResponse update(String id, AccountUpdateRequest req) {
        Account current = accessGuard.currentAccount();
        boolean isAdmin = current.getRole() == Role.ADMIN;
        boolean isSelf = current.getId().equals(id);

        if (req.getRole() != null) {
            throw new AppException(ErrorCode.UN_AUTHORIZED, "Không thể đổi vai trò của tài khoản.");
        }
        if (!isAdmin && !isSelf) {
            throw new AppException(ErrorCode.UN_AUTHORIZED);
        }
        // An admin's review lever is locking/unlocking; only the account holder changes its own password.
        if (!isSelf && req.getPassword() != null) {
            throw new AppException(ErrorCode.UN_AUTHORIZED, "Chỉ chủ tài khoản mới đổi được mật khẩu.");
        }
        if (!isAdmin && req.getStatus() != null) {
            throw new AppException(ErrorCode.UN_AUTHORIZED, "Chỉ quản trị viên mới khoá hoặc mở tài khoản.");
        }

        Account entity = accountRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found id=" + id));
        accountMapper.updateEntity(entity, req);
        if (req.getStatus() != null) {
            if (!req.getStatus() && entity.getRole() == Role.ADMIN) {
                throw new AppException(ErrorCode.UN_AUTHORIZED, "Không khoá được tài khoản quản trị.");
            }
            entity.setLocked(!req.getStatus());
            // Who locked whom, for the day someone asks why they cannot sign in.
            log.warn(
                    "Account {} ({}) {} by {}",
                    entity.getUsername(),
                    entity.getId(),
                    req.getStatus() ? "unlocked" : "locked",
                    current.getUsername());
        }
        if (req.getPassword() != null) {
            // Without this, whoever held a session - a phone left unlocked, a stolen token - could set a new
            // password and keep the account for good.
            if (req.getCurrentPassword() == null
                    || !passwordEncoder.matches(req.getCurrentPassword(), entity.getPassword())) {
                // Counted only on a miss, so guessing the current password from a held session stays slow.
                rateLimiter.check(
                        "password-change:" + entity.getId(),
                        WRONG_CURRENT_PASSWORD_PER_HOUR,
                        java.time.Duration.ofHours(1),
                        ErrorCode.TOO_MANY_REQUESTS);
                throw new AppException(ErrorCode.INCORRECT_ACCOUNT_OR_PASSWORD, "Mật khẩu hiện tại không đúng.");
            }
            PasswordPolicy.require(entity.getUsername(), req.getPassword());
            entity.setPassword(passwordEncoder.encode(req.getPassword()));
            // Every session from before - a stolen phone's included - ends here; the holder signs in again.
            entity.setCredentialsChangedAt(new java.util.Date());
        }
        return accountMapper.toResponse(accountRepository.save(entity));
    }

    @Override
    public AccountResponse getById(String id) {
        // Usernames and roles of every account were readable by any signed-in caller - the list a password
        // guesser needs. The app never calls this for anyone but itself.
        accessGuard.requireSelfOrAdmin(id);
        Account entity = accountRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found id=" + id));
        return accountMapper.toResponse(entity);
    }

    @Override
    public PageResponse<AccountResponse> getAll(int page, int size) {
        accessGuard.requireAdmin();
        Pageable pageable = Paging.of(page, size, Sort.by("id").descending());
        Page<AccountResponse> data = accountRepository.findAll(pageable).map(accountMapper::toResponse);
        return PageResponse.from(data);
    }

    @Transactional
    @Override
    @org.springframework.transaction.annotation.Transactional
    public void delete(String id) {
        accessGuard.requireAdmin();
        Account entity = accountRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found id=" + id));
        // The admin is the only one who can unlock, review and delete; removing it leaves nobody to.
        if (entity.getRole() == Role.ADMIN) {
            throw new AppException(ErrorCode.UN_AUTHORIZED, "Không xoá được tài khoản quản trị.");
        }
        // Transactional: an account still referenced (a guest profile, a branch it manages) fails with 409, and its
        // inbox and devices used to be gone by then already.
        // The inbox and device registrations belong to the account and go with it.
        notificationRepository.deleteAllByAccountId(id);
        deviceTokenRepository.deleteAllByAccountId(id);
        try {
            accountRepository.delete(entity);
            accountRepository.flush();
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // Still the account of a guest profile, a branch it manages, a chain or an employee: the generic 409
            // "duplicate data" told the admin nothing. The transaction rolls back, inbox and devices included.
            throw new IllegalArgumentException(
                    "Tài khoản còn gắn với hồ sơ khách, cơ sở, chuỗi hoặc nhân viên - hãy gỡ những mục đó trước.");
        }
    }

    static final int WRONG_CURRENT_PASSWORD_PER_HOUR = 5;

    static final int USERNAME_MIN = 6;
    static final int USERNAME_MAX = 50;

    /**
     * The app's own rule (at least 6 characters, no spaces), now also the server's: customer sign-up took an empty
     * name, one with spaces at either end - which then never matched at login - or a thousand characters.
     */
    static void checkUsername(String username) {
        if (username == null || username.length() < USERNAME_MIN || username.length() > USERNAME_MAX) {
            throw new IllegalArgumentException(
                    "Tên đăng nhập dài từ " + USERNAME_MIN + " đến " + USERNAME_MAX + " ký tự.");
        }
        if (username.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("Tên đăng nhập không được có khoảng trắng.");
        }
    }
}
