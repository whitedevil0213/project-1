package dev.clarity.labs.domain;

import java.math.BigDecimal;

public record Observation(LabTest test, BigDecimal value, String unit, BigDecimal lower, BigDecimal upper) {}
