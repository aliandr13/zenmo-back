package com.github.aliandr13.zenmo.email;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class EmailScheduleTest {

    private final EmailWorker worker = mock(EmailWorker.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(EmailWorker.class, () -> worker)
            .withUserConfiguration(EmailSchedule.class)
            .withPropertyValues("zenmo.mail.poll-interval=1h");

    @Test
    void notScheduledWhenDisabledOrNotSet() {
        runner.run(context -> assertThat(context).doesNotHaveBean(EmailSchedule.class));
        runner.withPropertyValues("zenmo.mail.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(EmailSchedule.class));
    }

    @Test
    void startupFailsWithoutThePasswordOfTheSmtpUser() {
        runner.withPropertyValues("zenmo.mail.enabled=true", "spring.mail.username=resend", "spring.mail.password=")
                .run(context -> assertThat(context).getFailure().rootCause()
                        .hasMessageContaining("ZENMO_MAIL_PASSWORD"));
    }

    @Test
    void runsTheWorkerWhenEnabled() {
        runner.withPropertyValues("zenmo.mail.enabled=true", "spring.mail.username=resend", "spring.mail.password=key")
                .run(context -> context.getBean(EmailSchedule.class).sendDueEmails());

        verify(worker).sendDueEmails();
    }

    @Test
    void noPasswordIsNeededWithoutAnSmtpUser() {
        runner.withPropertyValues("zenmo.mail.enabled=true", "spring.mail.username=")
                .run(context -> assertThat(context).hasSingleBean(EmailSchedule.class));
    }
}
