package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import com.vanmo.booking_app_be.dto.request.DeviceTokenRequest;
import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.DeviceToken;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.event.PushNotificationListener;
import com.vanmo.booking_app_be.mapper.NotificationMapper;
import com.vanmo.booking_app_be.repository.AccountRepository;
import com.vanmo.booking_app_be.repository.DeviceTokenRepository;
import com.vanmo.booking_app_be.repository.NotificationRepository;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.PushNotificationSender;

/** Every push goes to all of an account's tokens, and any string is accepted as one - so their number is capped. */
class DeviceTokenCapTest {

    private final DeviceTokenRepository devices = mock(DeviceTokenRepository.class);
    private final AccessGuard guard = mock(AccessGuard.class);
    private final NotificationServiceImpl service = new NotificationServiceImpl(
            mock(NotificationRepository.class),
            devices,
            mock(AccountRepository.class),
            mock(NotificationMapper.class),
            guard,
            mock(ApplicationEventPublisher.class),
            mock(PushNotificationSender.class),
            mock(PushNotificationListener.class));
    private final Account me = Account.builder().id("a").role(Role.CUSTOMER).build();

    private List<DeviceToken> registered(int count) {
        List<DeviceToken> list = new ArrayList<>();
        IntStream.range(0, count)
                .forEach(i -> list.add(DeviceToken.builder()
                        .id((long) (count - i))
                        .token("t" + (count - i))
                        .account(me)
                        .build()));
        return list;
    }

    private DeviceTokenRequest request(String token) {
        DeviceTokenRequest req = new DeviceTokenRequest();
        req.setToken(token);
        req.setPlatform("android");
        return req;
    }

    @Test
    @SuppressWarnings("unchecked")
    void theOldestDevicesDropOffPastTen() {
        when(guard.currentAccount()).thenReturn(me);
        when(devices.findByToken(any())).thenReturn(Optional.empty());
        List<DeviceToken> newestFirst = registered(12);
        when(devices.findByAccount_IdOrderByOnUpdateDescIdDesc("a")).thenReturn(newestFirst);

        service.registerDevice(request("t12"));

        ArgumentCaptor<Iterable<DeviceToken>> dropped = ArgumentCaptor.forClass(Iterable.class);
        verify(devices).deleteAll(dropped.capture());
        assertThat(dropped.getValue()).extracting(DeviceToken::getToken).containsExactly("t2", "t1");
    }

    @Test
    void tenDevicesAreFine() {
        when(guard.currentAccount()).thenReturn(me);
        when(devices.findByToken(any())).thenReturn(Optional.empty());
        when(devices.findByAccount_IdOrderByOnUpdateDescIdDesc("a")).thenReturn(registered(10));

        service.registerDevice(request("t10"));

        verify(devices, never()).deleteAll(any());
    }
}
