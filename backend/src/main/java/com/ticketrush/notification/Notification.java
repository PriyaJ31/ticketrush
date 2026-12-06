package com.ticketrush.notification;

/** A message for one user. {@code to} is already masked, because notifications end up in logs. */
public record Notification(Long userId, String to, String subject, String body) {
}
