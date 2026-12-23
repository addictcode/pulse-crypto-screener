package dev.pulse.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Scheduled jobs as the backend runs them: on virtual threads, with one job unable to hold up another. */
class SchedulingTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
            .withPropertyValues("spring.threads.virtual.enabled=true")
            .withUserConfiguration(Jobs.class);

    @Test
    void aHangingJobDoesNotStopTheWatchdogs() {
        runner.run(context -> {
            Work work = context.getBean(Work.class);
            assertThat(work.hanging.await(5, TimeUnit.SECONDS)).isTrue();
            int before = work.watchdog.get();
            Thread.sleep(500);
            assertThat(work.watchdog.get()).isGreaterThan(before + 2);
            work.release.countDown();
        });
    }

    @Test
    void aSlowJobNeverRunsTwiceAtOnce() {
        runner.run(context -> {
            Work work = context.getBean(Work.class);
            Thread.sleep(600);
            assertThat(work.overlapped).isFalse();
            work.release.countDown();
        });
    }

    @Configuration
    @EnableScheduling
    @Import(SchedulingConfig.class)
    static class Jobs {

        @Bean
        Work work() {
            return new Work();
        }
    }

    static class Work {

        final CountDownLatch hanging = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger watchdog = new AtomicInteger();
        final AtomicInteger running = new AtomicInteger();
        final AtomicBoolean overlapped = new AtomicBoolean();

        /** An exchange that accepted the connection and never answered. */
        @Scheduled(fixedDelay = 50)
        void hang() throws InterruptedException {
            hanging.countDown();
            release.await(10, TimeUnit.SECONDS);
        }

        @Scheduled(fixedDelay = 50)
        void watchdog() {
            watchdog.incrementAndGet();
        }

        @Scheduled(fixedRate = 50)
        void slow() throws InterruptedException {
            if (running.incrementAndGet() > 1) {
                overlapped.set(true);
            }
            Thread.sleep(120);
            running.decrementAndGet();
        }
    }
}
