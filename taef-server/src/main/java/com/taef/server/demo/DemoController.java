package com.taef.server.demo;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Interactive demonstration endpoint allowing on-demand triggering of canonical
 * recovery scenarios in local development and demonstration environments.
 *
 * <p>Security & Safety: Gated behind {@code taef.demo.enabled: true} (disabled by default).
 */
@RestController
@RequestMapping("/demo")
@ConditionalOnProperty(name = "taef.demo.enabled", havingValue = "true", matchIfMissing = false)
public class DemoController {

    private final DemonstrationService demonstrationService;

    public DemoController(DemonstrationService demonstrationService) {
        this.demonstrationService = demonstrationService;
    }

    @PostMapping("/scenarios/{scenarioName}")
    public ResponseEntity<DemonstrationService.ScenarioExecutionResult> triggerScenario(
            @PathVariable("scenarioName") String scenarioName) {
        DemonstrationService.ScenarioExecutionResult result =
                demonstrationService.runScenario(scenarioName);
        return ResponseEntity.ok(result);
    }
}
