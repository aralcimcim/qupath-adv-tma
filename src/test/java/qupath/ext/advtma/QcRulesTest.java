package qupath.ext.advtma;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static qupath.ext.advtma.QcRules.Highlight.*;

class QcRulesTest {
    private QcRules.Decision decide(double coverage, double offset, boolean missing) {
        return QcRules.DEFAULTS.classify(new Tissue(coverage, 0, 0, offset, 90, 1, 100, 0, ""), missing);
    }

    @Test void rawBoundaries() {
        assertEquals(VERY_LITTLE, decide(Math.nextDown(5d), Double.NaN, false).highlight());
        assertEquals("Low tissue", decide(5, 0, false).reasons());
        assertEquals("Low tissue", decide(Math.nextDown(30d), 0, false).reasons());
        assertEquals("Partial tissue", decide(30, 0, false).reasons());
        assertEquals("Partial tissue", decide(Math.nextDown(60d), 0, false).reasons());
        assertEquals(CLEAR, decide(60, 20, false).highlight());
        assertEquals(OFFSET, decide(60, Math.nextUp(20d), false).highlight());
        assertEquals(UNAVAILABLE, QcRules.DEFAULTS.classify(Tissue.unavailable("Error"), true).highlight());
    }

    @Test void compoundReasons() {
        var d = decide(60, 21, true);
        assertEquals(CONFLICT, d.highlight());
        assertTrue(d.reasons().contains("marked-missing") && d.reasons().contains("Possible offset"));
        assertTrue(decide(10, 25, true).reasons().contains("Low tissue"));
        assertFalse(decide(55, 25, true).reasons().contains("marked-missing"));
        assertEquals(VERY_LITTLE, decide(3, 25, false).highlight());
    }

    @Test void invalidThresholds() {
        assertThrows(IllegalArgumentException.class, () -> new QcRules(0, 30, 60, 20));
        assertThrows(IllegalArgumentException.class, () -> new QcRules(30, 30, 60, 20));
        assertThrows(IllegalArgumentException.class, () -> new QcRules(5, 60, 50, 20));
        assertThrows(IllegalArgumentException.class, () -> new QcRules(5, 30, 101, 20));
        assertThrows(IllegalArgumentException.class, () -> new QcRules(5, 30, 60, -1));
        assertThrows(IllegalArgumentException.class, () -> new QcRules(5, 30, 60, Double.NaN));
    }
}
