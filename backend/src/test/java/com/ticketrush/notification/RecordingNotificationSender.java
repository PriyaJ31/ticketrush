package com.ticketrush.notification;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Replaces the logging sender in tests: remembers what was sent and can be told to fail. */
public class RecordingNotificationSender implements NotificationSender {

    public final List<Notification> sent = new CopyOnWriteArrayList<>();
    private final AtomicInteger failuresToInject = new AtomicInteger();

    /** The next {@code count} calls to send() throw, then it behaves normally again. */
    public void failNext(int count) {
        failuresToInject.set(count);
    }

    @Override
    public void send(Notification notification) {
        if (failuresToInject.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw new IllegalStateException("injected sender failure");
        }
        sent.add(notification);
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {
        @Bean
        @Primary
        RecordingNotificationSender recordingNotificationSender() {
            return new RecordingNotificationSender();
        }
    }
}
