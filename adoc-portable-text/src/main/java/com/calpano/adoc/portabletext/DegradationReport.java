package com.calpano.adoc.portabletext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * All that a conversion could not keep.
 *
 * @param degradations in the order in which they were met
 * @param message what they are, for people, with the same ones on one line
 */
public record DegradationReport(List<Degradation> degradations, String message) {

    static DegradationReport of(String what, List<Degradation> degradations) {
        Map<String, List<Degradation>> byMessage = new LinkedHashMap<>();
        degradations.forEach(it -> byMessage.computeIfAbsent(it.message(), key -> new ArrayList<>()).add(it));
        StringBuilder out = new StringBuilder(what).append(" could not be converted without loss:");
        byMessage.forEach((message, same) -> {
            out.append("\n- ").append(message);
            List<String> details = new ArrayList<>();
            if (same.size() > 1) {
                details.add(same.size() + "×");
            }
            same.stream().filter(it -> it.snippet() != null).limit(3).forEach(it -> details.add('"' + it.snippet() + '"'));
            if (!details.isEmpty()) {
                out.append(" (").append(String.join(", ", details)).append(')');
            }
        });
        return new DegradationReport(List.copyOf(degradations), out.toString());
    }
}
