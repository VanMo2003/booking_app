package com.vanmo.booking_app_be.controller;

import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.vanmo.booking_app_be.config.VNPayConfig;
import com.vanmo.booking_app_be.dto.common.ApiResponse;
import com.vanmo.booking_app_be.dto.response.BookingResponse;
import com.vanmo.booking_app_be.dto.response.PaymentResponse;
import com.vanmo.booking_app_be.entity.enums.PaymentStatus;
import com.vanmo.booking_app_be.service.BookingService;
import com.vanmo.booking_app_be.service.PaymentService;
import com.vanmo.booking_app_be.service.impl.PaymentServiceImpl;
import com.vanmo.booking_app_be.utils.VNPayUtil;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestController
@RequestMapping("/payment")
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class PaymentController {

    /** vnp_Amount is the amount paid in đồng times 100. Anything unreadable counts as not paid in full. */
    public static boolean paidInFull(String vnpAmount, java.math.BigDecimal total) {
        if (vnpAmount == null || total == null) {
            return false;
        }
        try {
            return Long.parseLong(vnpAmount.strip()) == PaymentServiceImpl.payableVnd(total) * 100L;
        } catch (NumberFormatException | IllegalStateException | ArithmeticException e) {
            return false;
        }
    }

    PaymentService paymentService;
    private final VNPayConfig vnPayConfig;
    private final BookingService bookingService;

    /**
     * Tạo URL thanh toán VNPay cho 1 booking
     *
     * FE gọi:
     * GET /payment/vn-pay?bookingId=123&amount=150000&bankCode=NCB
     *
     * - amount: KHÔNG còn được dùng - số tiền lấy từ tổng tiền của chính đơn. Vẫn nhận để bản app cũ không lỗi.
     * - bankCode: optional
     */
    @GetMapping("/vn-pay")
    public ApiResponse<PaymentResponse> pay(
            @RequestParam Long bookingId,
            @RequestParam(required = false) Long amount,
            @RequestParam(required = false) String bankCode,
            HttpServletRequest request) {
        if (bookingId == null || bookingId <= 0) {
            return ApiResponse.fail("bookingId is required", 400);
        }
        return ApiResponse.ok(paymentService.createVnPayPayment(request, bookingId, amount, bankCode));
    }

    @GetMapping("/vn-pay-callback")
    public ApiResponse<?> vnpayReturn(HttpServletRequest request) {

        String secureHash = request.getParameter("vnp_SecureHash");

        Map<String, String> vnpParams = VNPayUtil.getVnpParams(request);
        boolean valid = VNPayUtil.verifySignature(vnpParams, vnPayConfig.getSecretKey(), secureHash);

        if (!valid) {
            return ApiResponse.fail("Invalid signature", 404);
        }

        String txnRef = request.getParameter("vnp_TxnRef"); // bookingId_random
        Long bookingId = Long.parseLong(txnRef.split("_")[0]);

        BookingResponse bookingResponse = bookingService.getById(bookingId);

        // Once paid, no callback changes it: a signed URL can be replayed - an old failed attempt, or anything after
        // the payment window - and used to flip a PAID booking back to UNPAID or FAILED (a replayed success moved
        // paidAt, which the collections report reads).
        if (alreadySettled(bookingResponse.getPaymentStatus())) {
            return ApiResponse.ok("PAYMENT_ALREADY_DONE");
        }

        if (bookingResponse.getPaymentExpireAt() != null
                && bookingResponse.getPaymentExpireAt().isBefore(java.time.LocalDateTime.now())) {
            bookingService.updatePaymentStatus(bookingId, PaymentStatus.FAILED);
            return ApiResponse.ok("PAYMENT_EXPIRED");
        }

        String responseCode = request.getParameter("vnp_ResponseCode"); // "00" ok
        String transactionStatus = request.getParameter("vnp_TransactionStatus"); // "00" success

        boolean success = "00".equals(responseCode) && "00".equals(transactionStatus);

        // The signature proves VNPay sent these parameters, not that the amount paid is the booking's total -
        // the URL could have been created for any amount. Only an exact match marks the booking paid.
        if (success && !paidInFull(request.getParameter("vnp_Amount"), bookingResponse.getTotalAmount())) {
            log.error(
                    "VNPay amount {} does not match booking {} total {} - not marking it paid",
                    request.getParameter("vnp_Amount"),
                    bookingId,
                    bookingResponse.getTotalAmount());
            bookingService.updatePaymentStatus(bookingId, PaymentStatus.FAILED);
            return ApiResponse.ok("PAYMENT_AMOUNT_MISMATCH");
        }

        if (success) {
            bookingService.markPaidByVnPay(bookingId);
        } else {
            bookingService.updatePaymentStatus(bookingId, PaymentStatus.UNPAID);
        }

        return ApiResponse.ok(success ? "PAYMENT_SUCCESS" : "PAYMENT_FAILED");
    }

    public static boolean alreadySettled(String paymentStatus) {
        return PaymentStatus.PAID.name().equals(paymentStatus);
    }
}
