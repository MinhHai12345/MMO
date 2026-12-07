package com.mmo.module.fb.publish.job;

import com.mmo.core.cronjob.entity.CronJob;
import com.mmo.module.fb.publish.service.impl.ContentPublicationWorker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.quartz.JobExecutionContext;

import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ContentPublicationJobTest {

    @Mock
    private ContentPublicationWorker publicationWorker;

    @Mock
    private JobExecutionContext context;

    @Test
    void delegatesScheduledExecutionToPublicationWorker() {
        ContentPublicationJob job = new ContentPublicationJob(publicationWorker);
        CronJob cronJob = new CronJob();
        cronJob.setJobName("content-publication-worker");
        cronJob.setJobGroup("fb");

        job.executeInternal(context, cronJob);

        verify(publicationWorker).processDuePublications();
    }
}
