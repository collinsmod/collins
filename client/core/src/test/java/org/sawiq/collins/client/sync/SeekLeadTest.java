package org.sawiq.collins.client.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SeekLeadTest {

    @Test
    void lateStartGrowsTheLeadByTheDelayAndAMargin() {
        SeekLead lead = new SeekLead(800);
        lead.readyLate(500);
        assertTrue(lead.leadMs() >= 1_300);
    }

    @Test
    void idleWaitShrinksTheLeadByHalfOfWhatWasSpare() {
        SeekLead lead = new SeekLead(2_000);
        lead.readyEarly(1_120);
        assertEquals(1_500, lead.leadMs());
    }

    @Test
    void aWaitWithinTheMarginLeavesTheLeadAlone() {
        SeekLead lead = new SeekLead(900);
        lead.readyEarly(80);
        assertEquals(900, lead.leadMs());
    }

    @Test
    void leadStaysWithinBounds() {
        SeekLead lead = new SeekLead(500);
        for (int i = 0; i < 20; i++) {
            lead.readyEarly(10_000);
        }
        assertEquals(SeekLead.MIN_MS, lead.leadMs());
        for (int i = 0; i < 20; i++) {
            lead.readyLate(10_000);
        }
        assertEquals(SeekLead.MAX_MS, lead.leadMs());
    }

    /** A network that always needs 1.5 s: the lead settles just above it instead of drifting off. */
    @Test
    void settlesNearTheRealLoadingTime() {
        SeekLead lead = new SeekLead(800);
        for (int i = 0; i < 30; i++) {
            long loading = 1_500;
            if (lead.leadMs() < loading) {
                lead.readyLate(loading - lead.leadMs());
            } else {
                lead.readyEarly(lead.leadMs() - loading);
            }
        }
        assertTrue(lead.leadMs() >= 1_500 && lead.leadMs() <= 1_800, "lead " + lead.leadMs());
    }
}
