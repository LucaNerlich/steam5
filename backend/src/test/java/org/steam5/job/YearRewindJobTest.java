package org.steam5.job;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.steam5.service.YearRewindService;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class YearRewindJobTest {

    private YearRewindService yearRewindService;
    private YearRewindJob job;

    @BeforeEach
    void setUp() {
        yearRewindService = mock(YearRewindService.class);
        job = new YearRewindJob(yearRewindService);
    }

    @Test
    void execute_materializesFrozenWindows() throws JobExecutionException {
        when(yearRewindService.materializeFrozenWindows())
                .thenReturn(new YearRewindService.MaterializeResult(3, 10));
        job.execute(mock(JobExecutionContext.class));
        verify(yearRewindService).materializeFrozenWindows();
    }

    @Test
    void execute_rethrowsFailures() {
        doThrow(new RuntimeException("boom")).when(yearRewindService).materializeFrozenWindows();
        assertThrows(JobExecutionException.class, () -> job.execute(mock(JobExecutionContext.class)));
    }
}
