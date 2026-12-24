package com.vanmo.booking_app_be.service.impl;

import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;

import com.vanmo.booking_app_be.dto.request.PayrollCreateRequest;
import com.vanmo.booking_app_be.dto.request.PayrollUpdateRequest;
import com.vanmo.booking_app_be.dto.response.PageResponse;
import com.vanmo.booking_app_be.dto.response.PayrollResponse;
import com.vanmo.booking_app_be.entity.Employee;
import com.vanmo.booking_app_be.entity.Payroll;
import com.vanmo.booking_app_be.exception.ResourceNotFoundException;
import com.vanmo.booking_app_be.mapper.PayrollMapper;
import com.vanmo.booking_app_be.repository.EmployeeRepository;
import com.vanmo.booking_app_be.repository.PayrollRepository;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.PayrollService;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PayrollServiceImpl implements PayrollService {

    private final PayrollRepository payrollRepository;
    private final PayrollMapper payrollMapper;
    private final EmployeeRepository employeeRepository;
    private final AccessGuard accessGuard;

    @Override
    public PayrollResponse create(PayrollCreateRequest req) {
        Employee employee = employeeRepository
                .findById(req.getEmployeeId())
                .orElseThrow(() -> new ResourceNotFoundException("Employee not found id=" + req.getEmployeeId()));
        accessGuard.requireBranchManagerEditor(employee.getHotel().getId());

        requireOneSlipPerMonth(employee.getId(), req.getMonth(), null);
        Payroll entity = payrollMapper.toEntity(req);
        entity.setEmployee(employee);
        return payrollMapper.toResponse(payrollRepository.save(entity));
    }

    @Override
    public PayrollResponse update(Long id, PayrollUpdateRequest req) {
        Payroll entity = payrollRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payroll not found id=" + id));
        accessGuard.requireBranchManagerEditor(entity.getEmployee().getHotel().getId());
        checkPaidSlipUnchanged(entity, req);
        if (req.getMonth() != null) {
            requireOneSlipPerMonth(entity.getEmployee().getId(), req.getMonth(), entity.getId());
        }
        payrollMapper.updateEntity(entity, req);
        return payrollMapper.toResponse(payrollRepository.save(entity));
    }

    @Override
    public PayrollResponse getById(Long id) {
        Payroll entity = payrollRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payroll not found id=" + id));
        accessGuard.requireBranchManagerOrAbove(entity.getEmployee().getHotel().getId());
        return payrollMapper.toResponse(entity);
    }

    @Override
    public PageResponse<PayrollResponse> getAll(int page, int size) {
        accessGuard.requireAdmin();
        Pageable pageable = Paging.of(page, size, Sort.by("id").descending());
        Page<PayrollResponse> data = payrollRepository.findAll(pageable).map(payrollMapper::toResponse);
        return PageResponse.from(data);
    }

    @Override
    public void delete(Long id) {
        Payroll entity = payrollRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payroll not found id=" + id));
        accessGuard.requireBranchManagerEditor(entity.getEmployee().getHotel().getId());
        payrollRepository.delete(entity);
    }

    /**
     * One payslip per employee per month. A second one was accepted, and the profit reports spread every APPROVED/PAID
     * payslip over its month - the month's payroll cost doubled.
     */
    private void requireOneSlipPerMonth(Long employeeId, java.time.LocalDate month, Long exceptId) {
        if (month == null) {
            throw new IllegalArgumentException("Chọn tháng của phiếu lương.");
        }
        java.time.YearMonth ym = java.time.YearMonth.from(month);
        if (payrollRepository.existsInMonth(employeeId, ym.atDay(1), ym.atEndOfMonth(), exceptId)) {
            throw new IllegalArgumentException("Nhân viên này đã có phiếu lương tháng " + ym + ".");
        }
    }

    /**
     * A paid payslip is money already handed over and a cost the profit reports have counted: changing its amount or
     * month afterwards rewrote a closed month's profit. Re-sending the same values is still fine.
     */
    static void checkPaidSlipUnchanged(Payroll slip, PayrollUpdateRequest req) {
        if (slip.getStatus() != com.vanmo.booking_app_be.entity.enums.PayrollStatus.PAID) {
            return;
        }
        boolean changes = (req.getMonth() != null && !req.getMonth().equals(slip.getMonth()))
                || (req.getTotalSalary() != null
                        && (slip.getTotalSalary() == null
                                || req.getTotalSalary().compareTo(slip.getTotalSalary()) != 0))
                || (req.getStatus() != null
                        && !"PAID".equalsIgnoreCase(req.getStatus().strip()));
        if (changes) {
            throw new IllegalStateException("Phiếu lương đã trả nên không sửa được số tiền, tháng hay trạng thái.");
        }
    }
}
