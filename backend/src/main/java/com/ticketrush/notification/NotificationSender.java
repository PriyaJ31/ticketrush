package com.ticketrush.notification;

/** Delivers a notification. Swap the implementation for a real email or SMS provider without touching the rest. */
public interface NotificationSender {

    void send(Notification notification);
}
