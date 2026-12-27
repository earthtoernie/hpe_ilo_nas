package com.earthtoernie.ilo.model;

public record SensorReading(
        String category,
        String name,
        String reading,
        String status
) {
}
