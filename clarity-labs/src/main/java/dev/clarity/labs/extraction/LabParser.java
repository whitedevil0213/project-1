package dev.clarity.labs.extraction;

import dev.clarity.labs.domain.LabTest;
import dev.clarity.labs.domain.Observation;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Component
public class LabParser {
    private static final String NUMBER = "[0-9]{1,7}(?:\\.[0-9]{1,6})?";
    private static final Pattern RESULT = Pattern.compile(
            "^\\s*(" + NUMBER + ")\\s+(?:(?:L|H|LOW|HIGH)\\s+)?([\\p{L}]+(?:/[\\p{L}]+)?)"
                    + "(?:\\s+(" + NUMBER + ")\\s*[-–—]\\s*(" + NUMBER + "))?\\s*(?:[LH]|LOW|HIGH)?\\s*$",
            Pattern.CASE_INSENSITIVE);
    private static final Map<LabTest, Pattern> LABELS = Map.of(
            LabTest.HEMOGLOBIN, label("hemoglobin|haemoglobin|hgb|hb"),
            LabTest.MCV, label("mean corpuscular volume|mcv"),
            LabTest.FERRITIN, label("(?:serum )?ferritin")
    );

    public Extraction parse(List<PageText> pages) {
        Map<LabTest, List<Candidate>> matches = new EnumMap<>(LabTest.class);
        for (PageText page : pages) {
            for (String rawLine : page.text().split("\\R")) {
                String line = rawLine.strip().replace('\u00a0', ' ');
                for (var entry : LABELS.entrySet()) {
                    var labelMatch = entry.getValue().matcher(line);
                    if (!labelMatch.find()) continue;
                    var result = RESULT.matcher(line.substring(labelMatch.end()));
                    Observation observation = null;
                    if (result.matches()) {
                        observation = new Observation(entry.getKey(), decimal(result.group(1)),
                                result.group(2), decimal(result.group(3)), decimal(result.group(4)));
                    }
                    matches.computeIfAbsent(entry.getKey(), test -> new ArrayList<>())
                            .add(new Candidate(observation, page.number(), line));
                }
            }
        }

        List<ExtractedRow> rows = new ArrayList<>();
        for (LabTest test : LabTest.values()) {
            List<Candidate> candidates = matches.getOrDefault(test, List.of());
            if (candidates.isEmpty()) {
                rows.add(new ExtractedRow(test, null, List.of(), "A matching row was not found."));
            } else if (candidates.size() > 1) {
                rows.add(new ExtractedRow(test, null, candidates,
                        "Multiple rows matched. Enter the intended result from the original."));
            } else {
                Observation suggested = candidates.getFirst().observation();
                String note = "";
                if (suggested == null || test.canonicalUnit(suggested.unit()).isEmpty()) {
                    note = "Check the original. The value, layout, or unit could not be read.";
                    suggested = null;
                } else if (suggested.lower() == null) {
                    note = "Enter both reference limits if the lab printed them.";
                }
                rows.add(new ExtractedRow(test, suggested, candidates, note));
            }
        }

        return new Extraction(pages, rows);
    }

    public boolean hasSupportedValue(String text) {
        return parse(List.of(new PageText(1, "PDF text", text))).rows().stream()
                .anyMatch(row -> row.suggested() != null);
    }

    private static Pattern label(String options) {
        return Pattern.compile("^(?:" + options + ")(?:\\s*\\((?:HGB|Hb|MCV)\\))?(?=\\s|:|$)\\s*:?\\s*",
                Pattern.CASE_INSENSITIVE);
    }

    private static BigDecimal decimal(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    public record PageText(int number, String method, String text) {}
    public record Candidate(Observation observation, int page, String excerpt) {}
    public record ExtractedRow(LabTest test, Observation suggested, List<Candidate> sources, String note) {}
    public record Extraction(List<PageText> pages, List<ExtractedRow> rows) {}
}
