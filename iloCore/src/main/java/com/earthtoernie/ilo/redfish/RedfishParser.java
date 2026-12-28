package com.earthtoernie.ilo.redfish;

import com.earthtoernie.ilo.model.NasStatus;
import com.earthtoernie.ilo.model.SensorReading;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure JSON parser for HPE iLO 5 Redfish payloads.
 */
public final class RedfishParser {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private RedfishParser() {}

    public record ServiceRootInfo(
            String product,
            String iloTag,
            String iloVersion,
            String redfishVersion,
            String fqdn
    ) {}

    public static ServiceRootInfo parseServiceRoot(String rootJson) throws IOException {
        JsonNode root = MAPPER.readTree(rootJson);
        String product = textOr(root, "Product", "Unknown Server");
        String redfishVersion = textOr(root, "RedfishVersion", "Unknown");

        JsonNode hpe = root.path("Oem").path("Hpe");
        String iloTag = textOr(hpe.path("Moniker"), "PRODTAG", "HPE iLO");
        String fqdn = "";
        String iloVersion = "";
        JsonNode managers = hpe.path("Manager");
        if (managers.isArray() && !managers.isEmpty()) {
            JsonNode mgr = managers.get(0);
            fqdn = textOr(mgr, "FQDN", "");
            JsonNode langs = mgr.path("Languages");
            if (langs.isArray() && !langs.isEmpty()) {
                iloVersion = textOr(langs.get(0), "Version", "");
            }
        }
        String fullIloVersion = iloVersion.isEmpty() ? iloTag : iloTag + " v" + iloVersion;
        return new ServiceRootInfo(product, iloTag, fullIloVersion, redfishVersion, fqdn);
    }

    public static NasStatus parseStatus(
            ServiceRootInfo rootInfo,
            String systemJson,
            String thermalJson,
            String powerJson,
            Instant fetchedAt
    ) throws IOException {
        JsonNode sys = MAPPER.readTree(systemJson);

        String powerState = textOr(sys, "PowerState", "Unknown");
        String postState = textOr(sys.path("Oem").path("Hpe"), "PostState", "Unknown");
        JsonNode statusNode = sys.path("Status");
        String health = textOr(statusNode, "HealthRollup", textOr(statusNode, "Health", "Unknown"));
        String model = textOr(sys, "Model", rootInfo != null ? rootInfo.product() : "Unknown");
        String manufacturer = textOr(sys, "Manufacturer", "HPE");
        String serial = textOr(sys, "SerialNumber", "Unknown");
        String bios = textOr(sys, "BiosVersion", "Unknown");
        String hostName = textOr(sys, "HostName", "");
        String iloVersion = rootInfo != null ? rootInfo.iloVersion() : "HPE iLO";

        List<SensorReading> sensors = new ArrayList<>();
        if (thermalJson != null && !thermalJson.isBlank()) {
            parseThermalSensors(MAPPER.readTree(thermalJson), sensors);
        }

        Double consumedWatts = null;
        Double capacityWatts = null;
        if (powerJson != null && !powerJson.isBlank()) {
            JsonNode power = MAPPER.readTree(powerJson);
            JsonNode powerControl = power.path("PowerControl");
            if (powerControl.isArray() && !powerControl.isEmpty()) {
                JsonNode pc = powerControl.get(0);
                if (pc.hasNonNull("PowerConsumedWatts")) {
                    consumedWatts = pc.get("PowerConsumedWatts").asDouble();
                }
                if ((consumedWatts == null || consumedWatts <= 0.0)
                        && pc.path("PowerMetrics").hasNonNull("AverageConsumedWatts")) {
                    double avg = pc.path("PowerMetrics").get("AverageConsumedWatts").asDouble();
                    if (avg > 0.0) {
                        consumedWatts = avg;
                    }
                }
                if (pc.hasNonNull("PowerCapacityWatts")) {
                    capacityWatts = pc.get("PowerCapacityWatts").asDouble();
                }
            }
            parsePowerSupplies(power, sensors);
        }

        return new NasStatus(
                powerState,
                postState,
                health,
                model,
                manufacturer,
                serial,
                bios,
                iloVersion,
                hostName,
                consumedWatts,
                capacityWatts,
                List.copyOf(sensors),
                fetchedAt
        );
    }

    private static void parseThermalSensors(JsonNode thermal, List<SensorReading> out) {
        JsonNode temps = thermal.path("Temperatures");
        if (temps.isArray()) {
            for (JsonNode t : temps) {
                JsonNode st = t.path("Status");
                String state = textOr(st, "State", "");
                if ("Absent".equalsIgnoreCase(state) || !t.hasNonNull("ReadingCelsius")) {
                    continue;
                }
                String name = textOr(t, "Name", "Temp Sensor");
                double celsius = t.get("ReadingCelsius").asDouble();
                String health = textOr(st, "Health", state.isEmpty() ? "OK" : state);
                out.add(new SensorReading("Temperature", name, String.format("%.0f °C", celsius), health));
            }
        }

        JsonNode fans = thermal.path("Fans");
        if (fans.isArray()) {
            for (JsonNode f : fans) {
                JsonNode st = f.path("Status");
                String state = textOr(st, "State", "");
                if ("Absent".equalsIgnoreCase(state) || !f.hasNonNull("Reading")) {
                    continue;
                }
                String name = textOr(f, "Name", "Fan");
                double reading = f.get("Reading").asDouble();
                String units = textOr(f, "ReadingUnits", "Percent");
                String unitSymbol = "Percent".equalsIgnoreCase(units) ? "%" : units;
                String health = textOr(st, "Health", state.isEmpty() ? "OK" : state);
                out.add(new SensorReading("Fan", name, String.format("%.0f %s", reading, unitSymbol), health));
            }
        }
    }

    private static void parsePowerSupplies(JsonNode power, List<SensorReading> out) {
        JsonNode psus = power.path("PowerSupplies");
        if (psus.isArray()) {
            for (JsonNode psu : psus) {
                JsonNode st = psu.path("Status");
                String state = textOr(st, "State", "");
                if ("Absent".equalsIgnoreCase(state)) {
                    continue;
                }
                String name = textOr(psu, "Name", "Power Supply");
                double lastWatts = psu.hasNonNull("LastPowerOutputWatts")
                        ? psu.get("LastPowerOutputWatts").asDouble()
                        : -1.0;
                double capWatts = psu.hasNonNull("PowerCapacityWatts")
                        ? psu.get("PowerCapacityWatts").asDouble()
                        : -1.0;
                String reading;
                if (lastWatts > 0.0) {
                    reading = String.format("%.0f W", lastWatts);
                } else if (capWatts > 0.0) {
                    reading = String.format("%.0f W cap", capWatts);
                } else {
                    reading = "Present (No Wattmeter)";
                }
                String health = textOr(st, "Health", state.isEmpty() ? "OK" : state);
                out.add(new SensorReading("Power", name, reading, health));
            }
        }
    }

    public static String parseErrorMessage(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        try {
            JsonNode root = MAPPER.readTree(body);
            JsonNode err = root.path("error");
            JsonNode ext = err.path("@Message.ExtendedInfo");
            if (ext.isArray() && !ext.isEmpty()) {
                JsonNode first = ext.get(0);
                String msg = textOr(first, "Message", "");
                if (!msg.isEmpty()) {
                    return msg;
                }
                String msgId = textOr(first, "MessageId", "");
                if (!msgId.isEmpty()) {
                    return msgId;
                }
            }
            return textOr(err, "message", "");
        } catch (IOException ignored) {
            return body.length() > 200 ? body.substring(0, 200) : body;
        }
    }

    private static String textOr(JsonNode node, String field, String fallback) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return fallback;
        }
        JsonNode child = node.get(field);
        if (child == null || child.isNull()) {
            return fallback;
        }
        String text = child.asText("");
        return text.isBlank() ? fallback : text;
    }
}
