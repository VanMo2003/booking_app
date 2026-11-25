package com.vanmo.booking_app_be.service.impl;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import jakarta.transaction.Transactional;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import com.vanmo.booking_app_be.dto.request.DeviceTokenRequest;
import com.vanmo.booking_app_be.dto.response.NotificationCountResponse;
import com.vanmo.booking_app_be.dto.response.NotificationResponse;
import com.vanmo.booking_app_be.dto.response.PageResponse;
import com.vanmo.booking_app_be.dto.response.TestPushResponse;
import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.DeviceToken;
import com.vanmo.booking_app_be.entity.Notification;
import com.vanmo.booking_app_be.entity.enums.NotificationType;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.event.PushNotificationListener;
import com.vanmo.booking_app_be.event.PushRequestedEvent;
import com.vanmo.booking_app_be.exception.ResourceNotFoundException;
import com.vanmo.booking_app_be.mapper.NotificationMapper;
import com.vanmo.booking_app_be.repository.AccountRepository;
import com.vanmo.booking_app_be.repository.DeviceTokenRepository;
import com.vanmo.booking_app_be.repository.NotificationRepository;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.NotificationService;
import com.vanmo.booking_app_be.service.PushNotificationSender;
import com.vanmo.booking_app_be.utils.AppLinks;
import com.vanmo.booking_app_be.utils.NotificationMessages;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {

    private final NotificationRepository notificationRepository;
    private final DeviceTokenRepository deviceTokenRepository;
    private final AccountRepository accountRepository;
    private final NotificationMapper notificationMapper;
    private final AccessGuard accessGuard;
    private final ApplicationEventPublisher eventPublisher;
    private final PushNotificationSender pushNotificationSender;
    private final PushNotificationListener pushNotificationListener;

    @Override
    public void notify(
            Account account,
            NotificationType type,
            NotificationMessages.Message message,
            String link,
            Long referenceId) {
        send(List.of(account), type, message, link, referenceId);
    }

    @Override
    public void notifyAdmins(
            NotificationType type, NotificationMessages.Message message, String link, Long referenceId) {
        send(accountRepository.findAllByRole(Role.ADMIN), type, message, link, referenceId);
    }

    @Override
    public void notifyAccounts(
            List<Account> accounts,
            NotificationType type,
            NotificationMessages.Message message,
            String link,
            Long referenceId) {
        send(accounts, type, message, link, referenceId);
    }

    private void send(
            List<Account> recipients,
            NotificationType type,
            NotificationMessages.Message message,
            String link,
            Long referenceId) {
        if (recipients.isEmpty()) {
            return;
        }
        notificationRepository.saveAll(recipients.stream()
                .map(account -> Notification.builder()
                        .account(account)
                        .type(type)
                        .title(message.title())
                        .body(message.body())
                        .link(link)
                        .referenceId(referenceId)
                        .build())
                .toList());

        Map<String, String> data = new HashMap<>();
        data.put("type", type.name());
        if (link != null) {
            data.put("link", link);
        }
        if (referenceId != null) {
            data.put("referenceId", referenceId.toString());
        }
        // Delivered after commit (PushNotificationListener), so a rolled-back review never reaches a phone.
        eventPublisher.publishEvent(new PushRequestedEvent(
                recipients.stream().map(Account::getId).toList(), message.title(), message.body(), data));
    }

    @Override
    public PageResponse<NotificationResponse> getMine(int page, int size) {
        Account current = accessGuard.currentAccount();
        Pageable pageable = PageRequest.of(
                page, size, Sort.by(Sort.Direction.DESC, "onCreate").and(Sort.by(Sort.Direction.DESC, "id")));
        return PageResponse.from(notificationRepository
                .findAllByAccount_Id(current.getId(), pageable)
                .map(notificationMapper::toResponse));
    }

    @Override
    public NotificationCountResponse countUnread() {
        Account current = accessGuard.currentAccount();
        return NotificationCountResponse.builder()
                .unread(notificationRepository.countByAccount_IdAndReadFalse(current.getId()))
                .build();
    }

    @Override
    public NotificationResponse markRead(Long id) {
        Account current = accessGuard.currentAccount();
        Notification notification = notificationRepository
                .findByIdAndAccount_Id(id, current.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Notification not found id=" + id));
        if (!notification.isRead()) {
            notification.setRead(true);
            notification = notificationRepository.save(notification);
        }
        return notificationMapper.toResponse(notification);
    }

    @Override
    public void markAllRead() {
        notificationRepository.markAllRead(accessGuard.currentAccount().getId());
    }

    @Override
    public TestPushResponse sendTestPush(int delaySeconds) {
        Account current = accessGuard.currentAccount();
        int delay = Math.max(0, Math.min(delaySeconds, 60));
        int devices = deviceTokenRepository
                .findTokensByAccountIds(List.of(current.getId()))
                .size();
        boolean enabled = pushNotificationSender.isEnabled();
        if (enabled && devices > 0) {
            NotificationMessages.Message message = NotificationMessages.testPush();
            PushRequestedEvent event = new PushRequestedEvent(
                    List.of(current.getId()),
                    message.title(),
                    message.body(),
                    Map.of("type", "TEST_PUSH", "link", AppLinks.deepLink(AppLinks.NOTIFICATIONS)));
            // Later, so the tester has time to swipe the app away; straight to the sender, no inbox row.
            CompletableFuture.delayedExecutor(delay, TimeUnit.SECONDS)
                    .execute(() -> pushNotificationListener.onPushRequested(event));
        }
        return TestPushResponse.builder()
                .pushEnabled(enabled)
                .devices(devices)
                .delaySeconds(delay)
                .build();
    }

    @Transactional
    @Override
    public void registerDevice(DeviceTokenRequest req) {
        Account current = accessGuard.currentAccount();
        String token = req.getToken().trim();
        // A device belongs to whoever signed in on it last.
        DeviceToken device = deviceTokenRepository
                .findByToken(token)
                .orElseGet(() -> DeviceToken.builder().token(token).build());
        device.setAccount(current);
        device.setPlatform(req.getPlatform());
        deviceTokenRepository.saveAndFlush(device);
        // Any string is accepted as a token, and every push goes to all of an account's tokens - so with no cap one
        // account could make each notification fan out to thousands of FCM calls. Old phones drop off the end.
        List<DeviceToken> devices = deviceTokenRepository.findByAccount_IdOrderByOnUpdateDescIdDesc(current.getId());
        if (devices.size() > MAX_DEVICES_PER_ACCOUNT) {
            deviceTokenRepository.deleteAll(devices.subList(MAX_DEVICES_PER_ACCOUNT, devices.size()));
        }
    }

    static final int MAX_DEVICES_PER_ACCOUNT = 10;

    @Override
    public void unregisterDevice(String token) {
        Account current = accessGuard.currentAccount();
        deviceTokenRepository
                .findByTokenAndAccount_Id(token.trim(), current.getId())
                .ifPresent(deviceTokenRepository::delete);
    }
}
