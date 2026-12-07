package dev.clarity.labs.domain;

import java.util.Locale;

public enum LabTest {
    HEMOGLOBIN("Hemoglobin", "g/dL, g/L"),
    MCV("Mean corpuscular volume", "fL"),
    FERRITIN("Ferritin", "ng/mL, µg/L");

    private final String label;
    private final String units;

    LabTest(String label, String units) {
        this.label = label;
        this.units = units;
    }

    public String label() { return label; }
    public String units() { return units; }

    public String canonicalUnit(String unit) {
        if (unit == null) return "";
        String normalized = unit.strip().toLowerCase(Locale.ROOT).replace('μ', 'µ');
        return switch (this) {
            case HEMOGLOBIN -> switch (normalized) {
                case "g/dl" -> "g/dL";
                case "g/l" -> "g/L";
                default -> "";
            };
            case MCV -> normalized.equals("fl") ? "fL" : "";
            case FERRITIN -> switch (normalized) {
                case "ng/ml" -> "ng/mL";
                case "µg/l", "ug/l" -> "µg/L";
                default -> "";
            };
        };
    }
}
