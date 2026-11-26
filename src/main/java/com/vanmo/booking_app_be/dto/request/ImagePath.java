package com.vanmo.booking_app_be.dto.request;

/**
 * What an image field may hold: a file this server stored ({@code /uploads/...}), an http(s) URL, or nothing (a blank
 * value clears the photo). Any string used to be accepted - a {@code javascript:} or {@code file:} URL, or a
 * {@code data:} URI megabytes long that every list response then carried.
 */
public final class ImagePath {

    public static final String PATTERN = "^$|^\\s*$|^(https?://|/?uploads/)\\S{1,2000}$";

    public static final String MESSAGE = "phải là ảnh đã tải lên (/uploads/...) hoặc một địa chỉ http(s)";

    private ImagePath() {}
}
