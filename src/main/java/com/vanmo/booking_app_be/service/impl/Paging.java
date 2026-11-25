package com.vanmo.booking_app_be.service.impl;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/**
 * Page requests built from the caller's {@code page}/{@code size}. They went straight into {@code PageRequest.of}: a
 * {@code size=1000000} loaded a whole table into memory, and a negative value was a 500. The app asks for at most
 * {@link #MAX_SIZE}.
 */
public final class Paging {

    public static final int MAX_SIZE = 100;

    private Paging() {}

    public static PageRequest of(int page, int size, Sort sort) {
        return PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_SIZE), sort);
    }

    public static PageRequest of(int page, int size) {
        return of(page, size, Sort.unsorted());
    }
}
