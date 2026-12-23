package com.copilot.vlance.eval;

import com.copilot.vlance.domain.EvalRunEntity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@TestPropertySource(properties = {
        "copilot.scheduler-enabled=false",
        "copilot.telegram.enabled=false",
        "copilot.llm.provider=mock"
})
class EvalRunnerServiceTest {

    @Autowired
    private EvalRunnerService evalRunnerService;

    @Test
    void runsAllFifteenGoldenCasesWithPerfectAccuracyAndGuardrailPassRate() {
        EvalRunEntity run = evalRunnerService.runGoldenEvaluation("junit-runner");

        assertThat(run.getId()).isNotNull();
        assertThat(run.getTotalCases()).isEqualTo(15);
        assertThat(run.getPassedCases()).isEqualTo(15);
        assertThat(run.getDecisionAccuracy()).isEqualTo(100.0);
        assertThat(run.getGuardrailPassRate()).isEqualTo(100.0);
    }
}
