package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.dto.response.EmployeeResponse;
import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.Employee;
import com.vanmo.booking_app_be.entity.enums.Role;

class StaffSalaryVisibilityTest {

    private final Account me = Account.builder().id("me").role(Role.STAFF).build();
    private final Account colleague = Account.builder().id("c").role(Role.STAFF).build();
    private final Account manager =
            Account.builder().id("m").role(Role.HOTEL_MANAGER).build();

    private EmployeeResponse response() {
        EmployeeResponse r = new EmployeeResponse();
        r.setSalary(new BigDecimal("8000000"));
        return r;
    }

    @Test
    void aStaffMemberSeesOnlyTheirOwnSalary() {
        Employee mine = Employee.builder().id(1L).account(me).build();
        Employee theirs = Employee.builder().id(2L).account(colleague).build();

        assertThat(EmployeeServiceImpl.withoutOthersSalary(me, mine, response()).getSalary())
                .isNotNull();
        assertThat(EmployeeServiceImpl.withoutOthersSalary(me, theirs, response())
                        .getSalary())
                .isNull();
    }

    @Test
    void theManagerSeesEveryone() {
        Employee theirs = Employee.builder().id(2L).account(colleague).build();
        assertThat(EmployeeServiceImpl.withoutOthersSalary(manager, theirs, response())
                        .getSalary())
                .isNotNull();
    }
}
