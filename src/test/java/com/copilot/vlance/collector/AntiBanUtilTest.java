package com.copilot.vlance.collector;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AntiBanUtilTest {

    private final AntiBanUtil antiBan = new AntiBanUtil();

    @Test
    void rotatesUserAgentsAndReturnsValidBrowserHeaders() {
        String first = antiBan.nextUserAgent();
        String second = antiBan.nextUserAgent();
        String random = antiBan.randomUserAgent();

        assertThat(first).startsWith("Mozilla/5.0");
        assertThat(second).startsWith("Mozilla/5.0").isNotEqualTo(first);
        assertThat(antiBan.getUserAgents()).contains(random);
    }

    @Test
    void clampsTimeoutWithinTenToFifteenSeconds() {
        assertThat(antiBan.clampTimeout(2_000)).isEqualTo(10_000);
        assertThat(antiBan.clampTimeout(12_500)).isEqualTo(12_500);
        assertThat(antiBan.clampTimeout(60_000)).isEqualTo(15_000);
    }

    @Test
    void randomDelayRespectsBounds() {
        long actual = antiBan.randomDelay(5, 15);
        assertThat(actual).isBetween(5L, 15L);
    }
}
