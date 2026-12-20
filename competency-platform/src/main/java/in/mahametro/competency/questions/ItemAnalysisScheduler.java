package in.mahametro.competency.questions;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Nightly psychometric item analysis job (Spec §5 & §9).
 */
@Component
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class ItemAnalysisScheduler {

    private static final Logger log = LoggerFactory.getLogger(ItemAnalysisScheduler.class);
    private final ItemAnalysisService itemAnalysisService;

    public ItemAnalysisScheduler(ItemAnalysisService itemAnalysisService) {
        this.itemAnalysisService = itemAnalysisService;
    }

    @Scheduled(cron = "0 0 2 * * *")
    public void runNightlyItemAnalysis() {
        var results = itemAnalysisService.runAllItemAnalysis();
        long demoted = results.stream().filter(r -> Question.STATUS_REVIEW.equalsIgnoreCase(r.getStatus())).count();
        log.info("Nightly item analysis completed: analyzed={} questions, flaggedForReview={}", results.size(), demoted);
    }
}
