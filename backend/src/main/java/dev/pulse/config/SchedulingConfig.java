package dev.pulse.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

import jakarta.annotation.PreDestroy;

/**
 * Runs the {@code @Scheduled} jobs. With virtual threads on, Spring Boot's own scheduler puts every
 * fixed-delay job on one shared thread, so one exchange that stopped answering would also stop the
 * watchdogs that reconnect the other; and it starts a fixed-rate job again while its last run is
 * still going. Here each job has room for a thread of its own and never overlaps with itself.
 */
@Configuration(proxyBeanMethods = false)
class SchedulingConfig implements SchedulingConfigurer {

    /** More than there are jobs (about twenty): idle virtual threads cost next to nothing. */
    private static final int THREADS = 32;

    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();

    SchedulingConfig() {
        scheduler.setPoolSize(THREADS);
        scheduler.setVirtualThreads(true);
        scheduler.setThreadNamePrefix("job-");
        scheduler.initialize();
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.setTaskScheduler(scheduler);
    }

    @PreDestroy
    void stop() {
        scheduler.shutdown();
    }
}
