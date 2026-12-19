package qupath.ext.advtma;

import java.util.ArrayList;

/** Percentage cutoffs evaluated on unrounded measurements. */
record QcRules(double veryLittle, double low, double substantial, double offset) {
    static final QcRules DEFAULTS = new QcRules(5, 30, 60, 20);

    QcRules {
        if (!(0 < veryLittle && veryLittle < low && low < substantial && substantial <= 100
                && 0 <= offset && offset <= 100))
            throw new IllegalArgumentException("Use 0 < very little < low < substantial ≤ 100 and offset 0–100.");
    }

    enum Highlight { UNAVAILABLE, LIMITED, CONFLICT, VERY_LITTLE, OFFSET, LOW, CLEAR }

    record Decision(String reasons, Highlight highlight) {
        boolean issue() { return highlight != Highlight.CLEAR; }
    }

    Decision classify(Tissue tissue, boolean missing) {
        if (!tissue.readable())
            return new Decision("Unable to assess · " + tissue.limitation(), Highlight.UNAVAILABLE);
        double value = tissue.coverage();
        boolean limited = !tissue.limitation().isEmpty();
        boolean conflict = value >= substantial && missing;
        boolean shifted = tissue.offset() > offset;
        var reasons = new ArrayList<String>();
        if (limited) reasons.add("Limited · " + tissue.limitation());
        if (conflict) reasons.add("Tissue in marked-missing core");
        reasons.add(value < veryLittle ? "Very little tissue · layout unknown"
                : value < low ? "Low tissue" : value < substantial ? "Partial tissue" : "Substantial tissue");
        if (shifted) reasons.add("Possible offset");
        return new Decision(String.join(" · ", reasons), limited ? Highlight.LIMITED
                : conflict ? Highlight.CONFLICT : value < veryLittle ? Highlight.VERY_LITTLE
                : shifted ? Highlight.OFFSET : value < substantial ? Highlight.LOW : Highlight.CLEAR);
    }
}
