package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.dto.request.PayrollCreateRequest;
import com.vanmo.booking_app_be.entity.Employee;
import com.vanmo.booking_app_be.entity.Hotel;
import com.vanmo.booking_app_be.mapper.PayrollMapper;
import com.vanmo.booking_app_be.repository.EmployeeRepository;
import com.vanmo.booking_app_be.repository.PayrollRepository;
import com.vanmo.booking_app_be.security.AccessGuard;

/** A second payslip for the same month doubled that month's payroll cost in the profit reports. */
class PayrollOnePerMonthTest {

    private final PayrollRepository payrolls = mock(PayrollRepository.class);
    private final EmployeeRepository employees = mock(EmployeeRepository.class);
    private final PayrollServiceImpl service =
            new PayrollServiceImpl(payrolls, mock(PayrollMapper.class), employees, mock(AccessGuard.class));

    private PayrollCreateRequest slip(LocalDate month) {
        PayrollCreateRequest req = new PayrollCreateRequest();
        req.setEmployeeId(4L);
        req.setMonth(month);
        req.setTotalSalary(new BigDecimal("5000000"));
        return req;
    }

    @Test
    void theSameMonthTwiceIsRefused() {
        when(employees.findById(4L))
                .thenReturn(Optional.of(Employee.builder()
                        .id(4L)
                        .hotel(Hotel.builder().id(1L).build())
                        .build()));
        when(payrolls.existsInMonth(eq(4L), eq(LocalDate.of(2026, 11, 1)), eq(LocalDate.of(2026, 11, 30)), isNull()))
                .thenReturn(true);

        assertThatThrownBy(() -> service.create(slip(LocalDate.of(2026, 11, 15))))
                .isInstanceOf(IllegalArgumentException.class);
        verify(payrolls, never()).save(any());
    }

    @Test
    void aSlipNeedsAMonth() {
        when(employees.findById(4L))
                .thenReturn(Optional.of(Employee.builder()
                        .id(4L)
                        .hotel(Hotel.builder().id(1L).build())
                        .build()));

        assertThatThrownBy(() -> service.create(slip(null))).isInstanceOf(IllegalArgumentException.class);
    }
}
