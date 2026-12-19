package qupath.ext.advtma;

import qupath.lib.objects.TMACoreObject;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/** Session state, keyed by native object identity. No interaction with the pixel server. */
final class QcResults {
    private final Map<TMACoreObject, Tissue> evidence;
    private final Map<TMACoreObject, QcRules.Decision> decisions = new IdentityHashMap<>();
    private final Set<TMACoreObject> dismissed = Collections.newSetFromMap(new IdentityHashMap<>());
    private final int unavailable;
    private boolean overlayChanged = true;

    QcResults(Map<TMACoreObject, Tissue> evidence) {
        this.evidence = new IdentityHashMap<>(evidence);
        unavailable = (int)evidence.values().stream().filter(t -> !t.readable()).count();
    }

    void classify(Review review, QcRules rules) {
        for (var row : review.rows) {
            var next = rules.classify(tissue(row), row.missing());
            if (!next.equals(decisions.put(row.core, next))) {
                dismissed.remove(row.core);
                overlayChanged = true;
            }
        }
    }

    void retainDismissals(QcResults previous) {
        if (previous == null) return;
        for (var core : previous.dismissed)
            if (previous.decisions.get(core).equals(decisions.get(core))) dismissed.add(core);
        overlayChanged = true;
    }

    boolean takeOverlayChange() {
        boolean changed = overlayChanged;
        overlayChanged = false;
        return changed;
    }

    Tissue tissue(Review.Row row) { return evidence.get(row.core); }
    QcRules.Decision decision(Review.Row row) { return decisions.get(row.core); }
    boolean dismissed(Review.Row row) { return dismissed.contains(row.core); }
    boolean queued(Review.Row row) { return row != null && decision(row).issue() && !dismissed(row); }
    void dismiss(Review.Row row) {
        if (queued(row)) {
            dismissed.add(row.core);
            overlayChanged = true;
        }
    }
    void restore() {
        dismissed.clear();
        overlayChanged = true;
    }
    int analyzed() { return evidence.size() - unavailable; }
    int unavailable() { return unavailable; }
    int dismissedCount() { return dismissed.size(); }
    long needsReview() { return decisions.values().stream().filter(QcRules.Decision::issue).count() - dismissed.size(); }
}
