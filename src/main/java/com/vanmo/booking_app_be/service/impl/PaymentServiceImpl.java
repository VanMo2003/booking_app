package com.vanmo.booking_app_be.service.impl;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.stereotype.Service;

import com.vanmo.booking_app_be.config.VNPayConfig;
import com.vanmo.booking_app_be.dto.response.PaymentResponse;
import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.Booking;
import com.vanmo.booking_app_be.entity.enums.BookingStatus;
import com.vanmo.booking_app_be.entity.enums.PaymentMethod;
import com.vanmo.booking_app_be.entity.enums.PaymentStatus;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;
import com.vanmo.booking_app_be.exception.ResourceNotFoundException;
import com.vanmo.booking_app_be.repository.BookingRepository;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.PaymentService;
import com.vanmo.booking_app_be.utils.VNPayUtil;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class PaymentServiceImpl implements PaymentService {
    /** Whole đồng, as VNPay takes it (times 100 on the wire). A missing total cannot be paid online. */
    public static long payableVnd(java.math.BigDecimal total) {
        if (total == null || total.signum() <= 0) {
            throw new IllegalStateException("Đơn chưa có tổng tiền hợp lệ nên chưa thanh toán online được.");
        }
        return total.setScale(0, java.math.RoundingMode.HALF_UP).longValueExact();
    }

    /** A guest pays only their own booking; anyone else falls through to the branch-editor check. */
    static boolean mayPayFor(Account caller, Booking booking) {
        if (caller.getRole() != Role.CUSTOMER) {
            return false;
        }
        Account owner =
                booking.getCustomer() == null ? null : booking.getCustomer().getAccount();
        return owner != null && owner.getId().equals(caller.getId());
    }

    VNPayConfig vnPayConfig;
    BookingRepository bookingRepository;
    AccessGuard accessGuard;

    @Override
    public PaymentResponse createVnPayPayment(
            HttpServletRequest request, Long bookingId, Long amount, String bankCode) {
        Booking booking = bookingRepository
                .findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found id=" + bookingId));

        // Anyone signed in used to be able to call this for any booking id: it reopens a FAILED payment and pushes
        // the 15-minute deadline forward, so a stranger could keep someone else's unpaid booking from expiring.
        Account caller = accessGuard.currentAccount();
        if (!mayPayFor(caller, booking)) {
            if (caller.getRole() == Role.CUSTOMER) {
                throw new AppException(ErrorCode.UN_AUTHORIZED, "Bạn chỉ thanh toán được đơn của chính mình.");
            }
            accessGuard.requireBranchEditor(booking.getHotel().getId());
        }

        if (booking.getPaymentMethod() != PaymentMethod.VN_PAY) {
            throw new IllegalStateException("Đơn này không chọn thanh toán VNPay.");
        }

        if (booking.getPaymentStatus() == PaymentStatus.PAID) {
            throw new IllegalStateException("Đơn đã được thanh toán.");
        }

        if (booking.getBookingStatus() == BookingStatus.CANCELED) {
            throw new IllegalStateException("Đơn đã huỷ, không thanh toán được.");
        }

        if (booking.getBookingStatus() == BookingStatus.COMPLETED) {
            throw new IllegalStateException("Đơn đã hoàn tất, không thanh toán được.");
        }

        if (booking.getPaymentStatus() == PaymentStatus.FAILED
                || (booking.getPaymentExpireAt() != null
                        && booking.getPaymentExpireAt().isBefore(LocalDateTime.now()))) {
            booking.setPaymentStatus(PaymentStatus.PENDING);
            booking.setPaymentExpireAt(LocalDateTime.now().plusMinutes(15));
            booking.setPaidAt(null);
            bookingRepository.saveAndFlush(booking);
        }

        if (booking.getPaymentStatus() == PaymentStatus.PENDING) {
            booking.setPaymentExpireAt(LocalDateTime.now().plusMinutes(15));
            bookingRepository.saveAndFlush(booking);
        }

        Map<String, String> vnpParamsMap = vnPayConfig.getVNPayConfig();

        ZoneId vietnamZone = ZoneId.of("Asia/Ho_Chi_Minh");
        ZonedDateTime now = ZonedDateTime.now(vietnamZone);

        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
        vnpParamsMap.put("vnp_CreateDate", now.format(formatter));
        vnpParamsMap.put("vnp_ExpireDate", now.plusMinutes(15).format(formatter));

        String txnRef = bookingId + "_" + VNPayUtil.getRandomNumber(8);
        vnpParamsMap.put("vnp_TxnRef", txnRef);

        // The booking's own total, never the caller's "amount": a client asking for amount=1000 used to get a
        // VNPay page for 1 000 đ, pay it, and have the booking marked PAID by the callback.
        vnpParamsMap.put("vnp_Amount", String.valueOf(payableVnd(booking.getTotalAmount()) * 100L));
        vnpParamsMap.put("vnp_OrderInfo", "Thanh toan booking " + bookingId);

        if (bankCode != null && !bankCode.isEmpty()) vnpParamsMap.put("vnp_BankCode", bankCode);

        vnpParamsMap.put("vnp_IpAddr", VNPayUtil.getIpAddress(request));

        String queryUrl = VNPayUtil.getPaymentURL(vnpParamsMap, true);
        String hashData = VNPayUtil.getPaymentURL(vnpParamsMap, false);
        String vnpSecureHash = VNPayUtil.hmacSHA512(vnPayConfig.getSecretKey(), hashData);
        queryUrl += "&vnp_SecureHash=" + vnpSecureHash;
        String paymentUrl = vnPayConfig.getVnp_PayUrl() + "?" + queryUrl;

        return PaymentResponse.builder()
                .code("oke")
                .message("success")
                .paymentUrl(paymentUrl)
                .build();
    }
}
