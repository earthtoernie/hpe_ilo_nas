package com.earthtoernie.ilo.model;

import java.time.Instant;
import java.util.List;

public record NasStatus(
        String powerState,
        String postState,
        String health,
        String model,
        String manufacturer,
        String serialNumber,
        String biosVersion,
        String iloVersion,
        String hostName,
        Double powerConsumedWatts,
        Double powerCapacityWatts,
        List<SensorReading> sensors,
        Instant fetchedAt
) {
    public boolean isPoweredOn() {
        return "On".equalsIgnoreCase(powerState);
    }

    public boolean isPoweredOff() {
        return "Off".equalsIgnoreCase(powerState);
    }

    public boolean isFinishedPost() {
        return "FinishedPost".equalsIgnoreCase(postState);
    }
}
