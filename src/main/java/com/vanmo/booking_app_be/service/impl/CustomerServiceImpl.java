package com.vanmo.booking_app_be.service.impl;

import java.util.List;

import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;

import com.vanmo.booking_app_be.dto.request.CustomerCreateRequest;
import com.vanmo.booking_app_be.dto.request.CustomerUpdateRequest;
import com.vanmo.booking_app_be.dto.response.CustomerResponse;
import com.vanmo.booking_app_be.dto.response.PageResponse;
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
import com.vanmo.booking_app_be.service.CustomerService;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CustomerServiceImpl implements CustomerService {

    private final CustomerRepository customerRepository;
    private final AccountRepository accountRepository;
    private final BookingRepository bookingRepository;
    private final CustomerMapper customerMapper;
    private final AccessGuard accessGuard;
    private final com.vanmo.booking_app_be.security.RequestRateLimiter rateLimiter;

    /** Failed walk-in claims per account per hour: a known phone number must not allow guessing names forever. */
    static final int FAILED_CLAIMS_PER_HOUR = 5;

    @Override
    public CustomerResponse create(CustomerCreateRequest req) {
        Customer entity = customerMapper.toEntity(req);

        if (req.getAccountId() == null || req.getAccountId().isBlank()) {
            // walk-in guest: front-desk staff records name/phone, no login account yet
            accessGuard.requireStaffOrAbove();
        } else {
            // Only for oneself: an admin used to be able to attach a guest profile to any account (staff included),
            // and a second profile for the same account made every findByAccount_Id lookup fail with a 500.
            Account caller = accessGuard.currentAccount();
            Account acc = accountRepository
                    .findById(req.getAccountId())
                    .orElseThrow(() -> new ResourceNotFoundException("Account not found id=" + req.getAccountId()));
            checkProfileOwner(caller, acc, customerRepository.findByAccount_Id(acc.getId()) != null);
            entity.setAccount(acc);
        }

        return customerMapper.toResponse(customerRepository.save(entity));
    }

    @Override
    public CustomerResponse update(Long id, CustomerUpdateRequest req) {
        Customer entity = customerRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Customer not found id=" + id));
        requireCustomerAccess(entity, true);
        customerMapper.updateEntity(entity, req);
        return customerMapper.toResponse(customerRepository.save(entity));
    }

    @Override
    public CustomerResponse getById(Long id) {
        Customer entity = customerRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Customer not found id=" + id));
        requireCustomerAccess(entity, false);
        return customerMapper.toResponse(entity);
    }

    @Override
    public PageResponse<CustomerResponse> getAll(int page, int size) {
        accessGuard.requireAdmin();
        Pageable pageable = Paging.of(page, size, Sort.by("id").descending());
        Page<CustomerResponse> data = customerRepository.findAll(pageable).map(customerMapper::toResponse);
        return PageResponse.from(data);
    }

    @Override
    public List<CustomerResponse> getAllByHotel(Long hotelId) {
        accessGuard.requireBranchStaffOrAbove(hotelId);
        return bookingRepository.findDistinctCustomersByHotelId(hotelId).stream()
                .map(customerMapper::toResponse)
                .toList();
    }

    @Override
    public List<CustomerResponse> searchByPhone(String phoneNumber) {
        accessGuard.requireStaffOrAbove();
        return customerRepository.findAllByPhoneNumber(phoneNumber).stream()
                .map(customerMapper::toResponse)
                .toList();
    }

    @Override
    public CustomerResponse linkByPhone(String phoneNumber, String fullName) {
        Account caller = accessGuard.currentAccount();
        if (caller.getRole() != Role.CUSTOMER) {
            throw new AppException(ErrorCode.UN_AUTHORIZED, "Only a customer account can claim a walk-in profile");
        }
        if (customerRepository.findByAccount_Id(caller.getId()) != null) {
            throw new AppException(ErrorCode.BAD_REQUEST, "This account already has a customer profile");
        }

        // The phone number alone handed a walk-in guest's profile - name, hometown and every stay - to whoever typed
        // it in. The name given at the desk must match too, and a wrong name reads exactly like an unknown number,
        // so the endpoint does not tell anyone which numbers are on file.
        Customer walkIn = customerRepository.findAllByPhoneNumberAndAccountIsNull(phoneNumber).stream()
                .filter(c -> sameName(c.getFullName(), fullName))
                .findFirst()
                .orElse(null);
        if (walkIn == null) {
            // Counted only on a miss, after which the answer is the same "not found" either way.
            rateLimiter.check(
                    "walk-in-claim:" + caller.getId(),
                    FAILED_CLAIMS_PER_HOUR,
                    java.time.Duration.ofHours(1),
                    ErrorCode.TOO_MANY_REQUESTS);
            throw new ResourceNotFoundException("No unlinked walk-in profile with phone=" + phoneNumber);
        }

        walkIn.setAccount(caller);
        return customerMapper.toResponse(customerRepository.save(walkIn));
    }

    @Override
    public void delete(Long id) {
        // Deleting a guest takes their bookings, conversations and messages with it (ON DELETE CASCADE); the app
        // never calls this. Admin only, like DELETE /accounts.
        accessGuard.requireAdmin();
        Customer entity = customerRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Customer not found id=" + id));
        customerRepository.delete(entity);
    }

    /**
     * GET, PUT and DELETE /customers/{id} had no check at all: any signed-in account - a guest who had just signed
     * up - could read every guest's name and phone by counting ids, change them, or delete them.
     *
     * <p>A guest reaches only their own profile. The branch side may read any (it can already look guests up by
     * phone at the front desk) and edit them - the app's guest screen does - but an admin, review-only everywhere,
     * may not edit.
     */
    static void checkCustomerAccess(Account caller, Customer customer, boolean write) {
        if (caller.getRole() == Role.CUSTOMER) {
            if (customer.getAccount() == null || !customer.getAccount().getId().equals(caller.getId())) {
                throw new AppException(ErrorCode.UN_AUTHORIZED);
            }
            return;
        }
        if (write && caller.getRole() == Role.ADMIN) {
            throw new AppException(ErrorCode.ADMIN_READ_ONLY);
        }
    }

    private void requireCustomerAccess(Customer customer, boolean write) {
        checkCustomerAccess(accessGuard.currentAccount(), customer, write);
    }

    /** Names as people type them: accents, case and spacing do not count. A missing name never matches. */
    static boolean sameName(String recorded, String typed) {
        String a = foldName(recorded);
        return !a.isEmpty() && a.equals(foldName(typed));
    }

    private static String foldName(String name) {
        if (name == null) {
            return "";
        }
        String n = java.text.Normalizer.normalize(
                        name.replace('đ', 'd').replace('Đ', 'D'), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        return n.trim().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
    }

    static void checkProfileOwner(Account caller, Account target, boolean alreadyHasProfile) {
        if (!caller.getId().equals(target.getId())) {
            throw new AppException(ErrorCode.UN_AUTHORIZED, "Chỉ tự tạo được hồ sơ khách cho tài khoản của mình.");
        }
        if (target.getRole() != Role.CUSTOMER) {
            throw new IllegalArgumentException("Chỉ tài khoản khách mới có hồ sơ khách.");
        }
        if (alreadyHasProfile) {
            throw new IllegalArgumentException("Tài khoản này đã có hồ sơ khách.");
        }
    }
}
