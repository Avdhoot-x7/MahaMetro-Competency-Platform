package in.mahametro.competency.questions;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** Difficulty mix for AI Studio: default 20% easy, 50% medium, 30% hard. */
class DifficultyMixTest {

    @Test
    void fiveQuestionsGiveOneEasyTwoMediumTwoHard() {
        assertArrayEquals(new int[]{1, 2, 2}, AiQuestionGeneratorService.mixCounts(5, 20, 50, 30));
    }

    @Test
    void batchFollowsThePercentages() {
        assertArrayEquals(new int[]{4, 10, 6}, AiQuestionGeneratorService.mixCounts(20, 20, 50, 30));
        assertArrayEquals(new int[]{20, 50, 30}, AiQuestionGeneratorService.mixCounts(100, 20, 50, 30));
        int[] seven = AiQuestionGeneratorService.mixCounts(7, 20, 50, 30);
        assertEquals(7, seven[0] + seven[1] + seven[2]);
    }

    @Test
    void mixMustAddUpTo100() {
        AiQuestionGeneratorService.StudioRequest req = new AiQuestionGeneratorService.StudioRequest();
        assertNotNull(QuestionStudioController.applyMix(req, true, 20, 50, 40));
        assertNotNull(QuestionStudioController.applyMix(req, true, -10, 80, 30));
        assertNull(QuestionStudioController.applyMix(req, true, 10, 60, 30));
        assertEquals(60, req.mixMedium);
    }
}
