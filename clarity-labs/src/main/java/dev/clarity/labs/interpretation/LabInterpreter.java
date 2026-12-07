package dev.clarity.labs.interpretation;

import dev.clarity.labs.domain.LabTest;
import dev.clarity.labs.domain.Observation;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Service
public class LabInterpreter {
    public Finding interpret(List<Observation> observations) {
        if (observations == null || observations.isEmpty() || observations.size() > LabTest.values().length) {
            throw new IllegalArgumentException("Enter one to three supported results.");
        }
        Map<LabTest, Evidence> byTest = new EnumMap<>(LabTest.class);
        for (Observation observation : observations) {
            Evidence evidence = assess(observation);
            if (byTest.putIfAbsent(evidence.test(), evidence) != null) {
                throw new IllegalArgumentException("Enter one reviewed result per test.");
            }
        }

        List<Evidence> evidence = Arrays.stream(LabTest.values())
                .map(test -> byTest.getOrDefault(test, new Evidence(test, State.MISSING, null))).toList();
        State hemoglobin = evidence.get(0).state();
        State mcv = evidence.get(1).state();
        State ferritin = evidence.get(2).state();
        Pattern pattern;
        if (hemoglobin == State.LOW && ferritin == State.LOW) {
            pattern = Pattern.LOW_HEMOGLOBIN_AND_FERRITIN;
        } else if (ferritin == State.LOW) {
            pattern = Pattern.LOW_FERRITIN;
        } else if (hemoglobin == State.LOW && mcv == State.LOW) {
            pattern = Pattern.LOW_HEMOGLOBIN_AND_MCV;
        } else if (hemoglobin == State.LOW) {
            pattern = Pattern.LOW_HEMOGLOBIN;
        } else if (evidence.stream().anyMatch(row -> row.state() == State.HIGH || row.state() == State.LOW)) {
            pattern = Pattern.OTHER_OUTSIDE_RANGE;
        } else if (evidence.stream().allMatch(row -> row.state() == State.WITHIN)) {
            pattern = Pattern.WITHIN_RANGES;
        } else {
            pattern = Pattern.INCOMPLETE;
        }
        return new Finding(pattern, evidence);
    }

    private Evidence assess(Observation observation) {
        if (observation == null || observation.test() == null || !validNumber(observation.value())) {
            throw new IllegalArgumentException("Enter a nonnegative decimal value for each included test.");
        }
        LabTest test = observation.test();
        String unit = test.canonicalUnit(observation.unit());
        if (unit.isEmpty()) {
            throw new IllegalArgumentException(test.label() + " requires one of these units: " + test.units() + ".");
        }
        BigDecimal lower = observation.lower();
        BigDecimal upper = observation.upper();
        var normalized = new Observation(test, observation.value(), unit, lower, upper);
        if (lower == null && upper == null) return new Evidence(test, State.NO_RANGE, normalized);
        if (!validNumber(lower) || !validNumber(upper) || lower.compareTo(upper) >= 0) {
            throw new IllegalArgumentException(test.label() + " needs both reference limits, in ascending order.");
        }
        State state = State.WITHIN;
        if (observation.value().compareTo(lower) < 0) state = State.LOW;
        if (observation.value().compareTo(upper) > 0) state = State.HIGH;
        return new Evidence(test, state, normalized);
    }

    private boolean validNumber(BigDecimal value) {
        return value != null && value.signum() >= 0 && value.scale() >= -6 && value.scale() <= 6
                && value.compareTo(BigDecimal.valueOf(10_000_000)) < 0;
    }

    public enum State { LOW, HIGH, WITHIN, NO_RANGE, MISSING }

    public enum Pattern {
        LOW_HEMOGLOBIN_AND_FERRITIN, LOW_FERRITIN, LOW_HEMOGLOBIN_AND_MCV,
        LOW_HEMOGLOBIN, OTHER_OUTSIDE_RANGE, WITHIN_RANGES, INCOMPLETE
    }

    public record Evidence(LabTest test, State state, Observation observation) {}
    public record Finding(Pattern pattern, List<Evidence> evidence) {}
}
