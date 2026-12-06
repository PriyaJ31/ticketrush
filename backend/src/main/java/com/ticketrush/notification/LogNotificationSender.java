package com.ticketrush.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** "Sends" notifications by writing them to the log, as the project brief asks. */
@Component
public class LogNotificationSender implements NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(LogNotificationSender.class);

    @Override
    public void send(Notification notification) {
        log.info("NOTIFICATION to={} subject=\"{}\" body=\"{}\"",
                notification.to(), notification.subject(), notification.body());
    }
}
