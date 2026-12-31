package com.zeti.uba.daily;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;

@Component
@ConditionalOnProperty(name = "uba.daily.enabled", havingValue = "true")
class DailyReviewScheduler {
    private static final Logger LOG = LoggerFactory.getLogger(DailyReviewScheduler.class);
    private final DailyReviewJobLoader loader;

    DailyReviewScheduler(DailyReviewJobLoader loader) {
        this.loader = loader;
    }

    @Scheduled(cron = "${uba.daily.cron:0 10 0 * * *}", zone = "Asia/Seoul")
    void createPreviousDay() {
        LocalDate date = LocalDate.now(ZoneId.of("Asia/Seoul")).minusDays(1);
        if (loader.createFor(date)) {
            LOG.info("UBA daily review queued: date={}", date);
        }
    }
}
