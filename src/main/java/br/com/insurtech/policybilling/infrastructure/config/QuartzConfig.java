package br.com.insurtech.policybilling.infrastructure.config;

import br.com.insurtech.policybilling.infrastructure.adapter.in.scheduler.BillingJob;
import br.com.insurtech.policybilling.infrastructure.adapter.in.scheduler.CancellationJob;
import br.com.insurtech.policybilling.infrastructure.adapter.in.scheduler.OutboxPublisherJob;
import br.com.insurtech.policybilling.infrastructure.adapter.in.scheduler.SuspensionJob;
import org.quartz.CronScheduleBuilder;
import org.quartz.Job;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.TimeZone;

@Configuration
public class QuartzConfig {
    @Bean
    public JobDetail billingJobDetail() { return job(BillingJob.class, "dailyBillingJob"); }

    @Bean
    public JobDetail suspensionJobDetail() { return job(SuspensionJob.class, "overduePolicySuspensionJob"); }

    @Bean
    public JobDetail cancellationJobDetail() { return job(CancellationJob.class, "overduePolicyCancellationJob"); }

    @Bean
    public JobDetail outboxPublisherJobDetail() { return job(OutboxPublisherJob.class, "outboxPublisherJob"); }

    @Bean
    public Trigger billingJobTrigger(JobDetail billingJobDetail, Clock clock,
            @Value("${app.billing.cron:0 0 0 * * ?}") String cron) {
        return trigger(billingJobDetail, "dailyBillingTrigger", cron, clock);
    }

    @Bean
    public Trigger suspensionJobTrigger(JobDetail suspensionJobDetail, Clock clock,
            @Value("${app.billing.suspension-cron:0 5 0 * * ?}") String cron) {
        return trigger(suspensionJobDetail, "overduePolicySuspensionTrigger", cron, clock);
    }

    @Bean
    public Trigger cancellationJobTrigger(JobDetail cancellationJobDetail, Clock clock,
            @Value("${app.billing.cancellation-cron:0 15 0 * * ?}") String cron) {
        return trigger(cancellationJobDetail, "overduePolicyCancellationTrigger", cron, clock);
    }

    @Bean
    public Trigger outboxPublisherJobTrigger(JobDetail outboxPublisherJobDetail, Clock clock,
            @Value("${app.outbox.cron:0/5 * * * * ?}") String cron) {
        return trigger(outboxPublisherJobDetail, "outboxPublisherTrigger", cron, clock);
    }

    private static JobDetail job(Class<? extends Job> type, String name) {
        return JobBuilder.newJob(type).withIdentity(name).requestRecovery().storeDurably().build();
    }

    private static Trigger trigger(JobDetail job, String name, String cron, Clock clock) {
        return TriggerBuilder.newTrigger().forJob(job).withIdentity(name)
                .withSchedule(CronScheduleBuilder.cronSchedule(cron)
                        .inTimeZone(TimeZone.getTimeZone(clock.getZone()))
                        .withMisfireHandlingInstructionFireAndProceed()).build();
    }
}
