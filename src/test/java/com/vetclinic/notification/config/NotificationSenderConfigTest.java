package com.vetclinic.notification.config;

import com.vetclinic.notification.NotificationSender;
import com.vetclinic.notification.RetryingNotificationSender;
import com.vetclinic.notification.domain.Channel;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class NotificationSenderConfigTest {

    @Test
    void theEmailSenderIsWrappedInTheRetryDecorator() {
        NotificationSender sender = new NotificationSenderConfig()
                .emailNotificationSender(mock(JavaMailSender.class), 3, 1000, 2);

        assertThat(sender).isInstanceOf(RetryingNotificationSender.class);
        assertThat(sender.channel()).isEqualTo(Channel.EMAIL);
    }
}
