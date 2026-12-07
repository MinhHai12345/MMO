package com.mmo.module.fb.publish.job;

import com.mmo.core.cronjob.entity.CronJob;
import com.mmo.core.cronjob.job.AbstractJob;
import com.mmo.module.fb.publish.service.impl.ContentPublicationWorker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.stereotype.Component;

/**
 * Quartz entry point for due content publications.
 *
 * <p>The worker owns eligibility, durable delivery claims, provider execution,
 * retry limits and attempt history. This job only provides the scheduler boundary.</p>
 */
@Slf4j
@Component
@DisallowConcurrentExecution
@RequiredArgsConstructor
public class ContentPublicationJob extends AbstractJob<CronJob> {

    private final ContentPublicationWorker publicationWorker;

    @Override
    protected void executeInternal(JobExecutionContext context, CronJob cronJob) {
        if (shouldStop()) {
            log.info("Publication execution was interrupted before processing started");
            return;
        }

        log.info("Starting scheduled content publication run: jobName={} jobGroup={}",
                cronJob.getJobName(), cronJob.getJobGroup());
        publicationWorker.processDuePublications();
        log.info("Scheduled content publication run completed: jobName={}", cronJob.getJobName());
    }
}
