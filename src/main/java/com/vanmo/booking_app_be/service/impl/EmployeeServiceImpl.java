package com.vanmo.booking_app_be.service.impl;

import java.util.List;

import jakarta.transaction.Transactional;

import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;

import com.vanmo.booking_app_be.dto.request.AccountCreateRequest;
import com.vanmo.booking_app_be.dto.request.EmployeeCreateRequest;
import com.vanmo.booking_app_be.dto.request.EmployeeUpdateRequest;
import com.vanmo.booking_app_be.dto.response.EmployeeResponse;
import com.vanmo.booking_app_be.dto.response.PageResponse;
import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.Employee;
import com.vanmo.booking_app_be.entity.Hotel;
import com.vanmo.booking_app_be.entity.Position;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.exception.ResourceNotFoundException;
import com.vanmo.booking_app_be.mapper.EmployeeMapper;
import com.vanmo.booking_app_be.repository.AccountRepository;
import com.vanmo.booking_app_be.repository.EmployeeRepository;
import com.vanmo.booking_app_be.repository.HotelRepository;
import com.vanmo.booking_app_be.repository.PositionRepository;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.AccountService;
import com.vanmo.booking_app_be.service.EmployeeService;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class EmployeeServiceImpl implements EmployeeService {
    private final EmployeeRepository employeeRepository;
    private final EmployeeMapper employeeMapper;
    private final AccountRepository accountRepository;
    private final HotelRepository hotelRepository;
    private final PositionRepository positionRepository;
    private final AccountService accountService;
    private final AccountServiceImpl accountServiceImpl;
    private final AccessGuard accessGuard;
    private final com.vanmo.booking_app_be.repository.PayrollRepository payrollRepository;

    @Transactional
    @Override
    public EmployeeResponse create(EmployeeCreateRequest req) {
        // Creates a STAFF login account, which admins may not do.
        Hotel hotel = accessGuard.requireBranchManagerEditor(req.getHotelId());

        AccountCreateRequest accountCreateRequest = AccountCreateRequest.builder()
                .username(req.getUsername())
                .password(req.getPassword())
                .role(Role.STAFF.name())
                .build();

        Account account = accountServiceImpl.createAccount(accountCreateRequest);

        Position position = positionRepository
                .findById(req.getPositionId())
                .orElseThrow(() -> new ResourceNotFoundException("Position not found id"));

        Employee entity = employeeMapper.toEntity(req);
        entity.setAccount(account);
        entity.setHotel(hotel);
        entity.setPosition(position);

        employeeRepository.save(entity);
        return employeeMapper.toResponse(entity);
    }

    @Override
    public EmployeeResponse update(Long id, EmployeeUpdateRequest req) {
        Employee entity = employeeRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Employee not found id=" + id));
        accessGuard.requireBranchManagerEditor(entity.getHotel().getId());
        employeeMapper.updateEntity(entity, req);
        return employeeMapper.toResponse(employeeRepository.save(entity));
    }

    @Override
    public EmployeeResponse getById(Long id) {
        Employee entity = employeeRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Employee not found id=" + id));
        accessGuard.requireBranchStaffOrAbove(entity.getHotel().getId());
        return withoutOthersSalary(accessGuard.currentAccount(), entity, employeeMapper.toResponse(entity));
    }

    /**
     * Staff read the branch's team list (the app finds its own branch through it), and with it every colleague's
     * salary. A staff member sees only their own; the manager and owner still see all of them.
     */
    static EmployeeResponse withoutOthersSalary(Account caller, Employee employee, EmployeeResponse response) {
        boolean own =
                employee.getAccount() != null && employee.getAccount().getId().equals(caller.getId());
        if (caller.getRole() == Role.STAFF && !own) {
            response.setSalary(null);
        }
        return response;
    }

    @Override
    public List<EmployeeResponse> getAllByHotelId(Long hotelId) {
        accessGuard.requireBranchStaffOrAbove(hotelId);
        Account caller = accessGuard.currentAccount();
        List<EmployeeResponse> data = employeeRepository.findAllByHotelId(hotelId).stream()
                .map(employee -> {
                    EmployeeResponse employeeResponse = employeeMapper.toResponse(employee);
                    employeeResponse.setPositionName(employee.getPosition().getName());

                    return withoutOthersSalary(caller, employee, employeeResponse);
                })
                .toList();
        return data;
    }

    @Override
    public PageResponse<EmployeeResponse> getAll(int page, int size) {
        accessGuard.requireAdmin();
        Pageable pageable = Paging.of(page, size, Sort.by("id").descending());
        Page<EmployeeResponse> data = employeeRepository.findAll(pageable).map(employeeMapper::toResponse);
        return PageResponse.from(data);
    }

    @Override
    @Transactional
    public void delete(Long id) {
        Employee entity = employeeRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Employee not found id=" + id));
        accessGuard.requireBranchManagerEditor(entity.getHotel().getId());
        // Payslips cascade with the employee, and the profit reports read them: deleting someone with payslips
        // silently took their pay out of every past month's payroll cost.
        if (payrollRepository.existsByEmployee_Id(id)) {
            throw new IllegalArgumentException(
                    "Nhân viên đã có phiếu lương - xoá sẽ làm mất chi phí lương trong báo cáo các tháng trước.");
        }
        // The STAFF login used to outlive its employee record. Locked rather than deleted: bookings it took
        // (handledBy) and the staff report still point at it, and an admin can still remove it.
        if (entity.getAccount() != null) {
            entity.getAccount().setLocked(true);
            accountRepository.save(entity.getAccount());
        }
        employeeRepository.delete(entity);
    }
}
