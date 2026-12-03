package br.com.insurtech.policybilling.integration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.quartz.*;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.quartz.SchedulerFactoryBean;
import javax.sql.DataSource;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.*;

class QuartzPersistenceIT extends PostgresRabbitSupport {
    @Test void durableJobAndTimezoneSurviveSchedulerRestartAndStillExecute() throws Exception {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl() + "&currentSchema=quartz_restart",
                POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).schemas("quartz_restart").load().migrate();
        var first = factory(source);
        var job = JobBuilder.newJob(ProbeJob.class).withIdentity("persisted-probe").storeDurably().build();
        var trigger = TriggerBuilder.newTrigger().withIdentity("persisted-cron").forJob(job)
                .withSchedule(CronScheduleBuilder.cronSchedule("0 0 0 1 1 ? 2099")
                        .inTimeZone(TimeZone.getTimeZone("America/Recife"))).build();
        try {
            first.getScheduler().scheduleJob(job, trigger);
        } finally {
            first.destroy();
        }
        var second = factory(source);
        try {
            var scheduler = second.getScheduler();
            assertThat(scheduler.getMetaData().isJobStoreSupportsPersistence()).isTrue();
            assertThat(scheduler.getMetaData().isJobStoreClustered()).isTrue();
            assertThat(scheduler.getJobDetail(job.getKey()).getJobClass()).isEqualTo(ProbeJob.class);
            var persisted = (CronTrigger) scheduler.getTrigger(trigger.getKey());
            assertThat(persisted.getTimeZone().getID()).isEqualTo("America/Recife");
            assertThat(persisted.getCronExpression()).isEqualTo("0 0 0 1 1 ? 2099");
            scheduler.start();
            scheduler.triggerJob(job.getKey());
            assertThat(ProbeJob.EXECUTED.await(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            second.destroy();
        }
    }

    private SchedulerFactoryBean factory(DataSource source) throws Exception {
        var factory = new SchedulerFactoryBean();
        factory.setDataSource(source);
        factory.setSchedulerName("restart-test");
        factory.setAutoStartup(false);
        factory.setWaitForJobsToCompleteOnShutdown(true);
        var properties = new Properties();
        properties.setProperty("org.quartz.scheduler.instanceId", "AUTO");
        properties.setProperty("org.quartz.jobStore.isClustered", "true");
        properties.setProperty("org.quartz.jobStore.driverDelegateClass", "org.quartz.impl.jdbcjobstore.PostgreSQLDelegate");
        properties.setProperty("org.quartz.threadPool.threadCount", "2");
        factory.setQuartzProperties(properties);
        factory.afterPropertiesSet();
        return factory;
    }

    public static class ProbeJob implements Job {
        static final CountDownLatch EXECUTED = new CountDownLatch(1);
        @Override public void execute(JobExecutionContext context) { EXECUTED.countDown(); }
    }
}
