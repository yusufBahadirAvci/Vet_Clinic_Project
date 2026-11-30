package com.vetclinic.notification.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * The thread pools that send notifications in the background (see AsyncNotificationDispatcher).
 * E-mail and SMS have their own pool and queue, so a stuck mail server can never delay an SMS.
 */
@Configuration
public class NotificationExecutorConfig {

    @Bean("emailNotificationExecutor")
    @ConditionalOnProperty(name = "vetclinic.notification.async", havingValue = "true", matchIfMissing = true)
    public TaskExecutor asyncEmailExecutor() {
        return pool("email-notification-");
    }

    @Bean("smsNotificationExecutor")
    @ConditionalOnProperty(name = "vetclinic.notification.async", havingValue = "true", matchIfMissing = true)
    public TaskExecutor asyncSmsExecutor() {
        return pool("sms-notification-");
    }

    private static ThreadPoolTaskExecutor pool(String threadNamePrefix) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix(threadNamePrefix);
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(200);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        return executor;
    }

    /**
     * For tests ({@code vetclinic.notification.async=false}): the caller waits until the message is sent, so a
     * test can read the outbox right after the request. The task still runs on its own thread: a database write
     * made on the committing thread from an after-commit callback would join the finished transaction and be lost.
     */
    @Bean("emailNotificationExecutor")
    @ConditionalOnProperty(name = "vetclinic.notification.async", havingValue = "false")
    public TaskExecutor waitingEmailExecutor() {
        return waiting();
    }

    @Bean("smsNotificationExecutor")
    @ConditionalOnProperty(name = "vetclinic.notification.async", havingValue = "false")
    public TaskExecutor waitingSmsExecutor() {
        return waiting();
    }

    private static TaskExecutor waiting() {
        return task -> {
            Thread thread = new Thread(task, "notification-test");
            thread.start();
            try {
                thread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
    }
}
