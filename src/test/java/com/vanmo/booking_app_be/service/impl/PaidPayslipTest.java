package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.dto.request.PayrollUpdateRequest;
import com.vanmo.booking_app_be.entity.Payroll;
import com.vanmo.booking_app_be.entity.enums.PayrollStatus;

/** Editing a paid payslip rewrote a closed month's profit. */
class PaidPayslipTest {

    private static Payroll slip(PayrollStatus status) {
        Payroll p = new Payroll();
        p.setStatus(status);
        p.setMonth(LocalDate.of(2026, 10, 1));
        p.setTotalSalary(new BigDecimal("5000000"));
        return p;
    }

    private static PayrollUpdateRequest req(LocalDate month, String total, String status) {
        PayrollUpdateRequest r = new PayrollUpdateRequest();
        r.setMonth(month);
        r.setTotalSalary(total == null ? null : new BigDecimal(total));
        r.setStatus(status);
        return r;
    }

    @Test
    void aPaidSlipKeepsItsAmountMonthAndStatus() {
        Payroll paid = slip(PayrollStatus.PAID);

        assertThatThrownBy(() -> PayrollServiceImpl.checkPaidSlipUnchanged(paid, req(null, "6000000", null)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() ->
                        PayrollServiceImpl.checkPaidSlipUnchanged(paid, req(LocalDate.of(2026, 11, 1), null, null)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> PayrollServiceImpl.checkPaidSlipUnchanged(paid, req(null, null, "APPROVED")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void reSendingTheSameValuesIsFine() {
        assertThatCode(() -> PayrollServiceImpl.checkPaidSlipUnchanged(
                        slip(PayrollStatus.PAID), req(LocalDate.of(2026, 10, 1), "5000000.00", "PAID")))
                .doesNotThrowAnyException();
    }

    @Test
    void anApprovedSlipMayStillChange() {
        assertThatCode(() -> PayrollServiceImpl.checkPaidSlipUnchanged(
                        slip(PayrollStatus.APPROVED), req(LocalDate.of(2026, 11, 1), "5200000", "PAID")))
                .doesNotThrowAnyException();
    }
}
