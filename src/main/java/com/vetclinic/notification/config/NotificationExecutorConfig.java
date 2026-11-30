package com.vetclinic.notification.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/** The thread pool that sends notifications in the background (see AsyncNotificationDispatcher). */
@Configuration
public class NotificationExecutorConfig {

    @Bean("notificationExecutor")
    @ConditionalOnProperty(name = "vetclinic.notification.async", havingValue = "true", matchIfMissing = true)
    public TaskExecutor asyncNotificationExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("notification-");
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
    @Bean("notificationExecutor")
    @ConditionalOnProperty(name = "vetclinic.notification.async", havingValue = "false")
    public TaskExecutor waitingNotificationExecutor() {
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
