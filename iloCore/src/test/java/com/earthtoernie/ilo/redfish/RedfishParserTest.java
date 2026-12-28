package com.earthtoernie.ilo.redfish;

import com.earthtoernie.ilo.model.NasStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class RedfishParserTest {

    @Test
    void parsesHpeIlo5ServiceRoot() throws Exception {
        String rootJson = """
                {
                  "Product": "ProLiant MicroServer Gen10 Plus",
                  "RedfishVersion": "1.20.0",
                  "Oem": {
                    "Hpe": {
                      "Manager": [
                        {
                          "FQDN": "ILO.localdomain",
                          "Languages": [{"Language": "en", "Version": "3.20"}]
                        }
                      ],
                      "Moniker": {
                        "PRODTAG": "HPE iLO 5"
                      }
                    }
                  }
                }
                """;

        RedfishParser.ServiceRootInfo info = RedfishParser.parseServiceRoot(rootJson);
        assertEquals("ProLiant MicroServer Gen10 Plus", info.product());
        assertEquals("HPE iLO 5", info.iloTag());
        assertEquals("HPE iLO 5 v3.20", info.iloVersion());
        assertEquals("1.20.0", info.redfishVersion());
        assertEquals("ILO.localdomain", info.fqdn());
    }

    @Test
    void parsesSystemThermalAndPowerStatus() throws Exception {
        RedfishParser.ServiceRootInfo root = new RedfishParser.ServiceRootInfo(
                "ProLiant MicroServer Gen10 Plus", "HPE iLO 5", "HPE iLO 5 v3.20", "1.20.0", "ILO.localdomain");

        String sysJson = """
                {
                  "PowerState": "On",
                  "Model": "ProLiant MicroServer Gen10 Plus",
                  "Manufacturer": "HPE",
                  "SerialNumber": "MXQ1234567",
                  "BiosVersion": "U48 v2.70",
                  "HostName": "nas.localdomain",
                  "Status": {"Health": "OK", "HealthRollup": "OK"},
                  "Oem": {"Hpe": {"PostState": "FinishedPost"}}
                }
                """;

        String thermalJson = """
                {
                  "Temperatures": [
                    {"Name": "01-Inlet Ambient", "ReadingCelsius": 23, "Status": {"State": "Enabled", "Health": "OK"}},
                    {"Name": "99-Absent", "ReadingCelsius": null, "Status": {"State": "Absent"}}
                  ],
                  "Fans": [
                    {"Name": "Fan 1", "Reading": 27, "ReadingUnits": "Percent", "Status": {"State": "Enabled", "Health": "OK"}}
                  ]
                }
                """;

        String powerJson = """
                {
                  "PowerControl": [
                    {"PowerConsumedWatts": 38, "PowerCapacityWatts": 180}
                  ],
                  "PowerSupplies": [
                    {"Name": "HpeServerPowerSupply", "LastPowerOutputWatts": 38, "Status": {"State": "Enabled", "Health": "OK"}}
                  ]
                }
                """;

        Instant now = Instant.parse("2026-12-27T00:00:00Z");
        NasStatus status = RedfishParser.parseStatus(root, sysJson, thermalJson, powerJson, now);

        assertTrue(status.isPoweredOn());
        assertTrue(status.isFinishedPost());
        assertEquals("OK", status.health());
        assertEquals("ProLiant MicroServer Gen10 Plus", status.model());
        assertEquals("U48 v2.70", status.biosVersion());
        assertEquals("nas.localdomain", status.hostName());
        assertEquals(38.0, status.powerConsumedWatts());
        assertEquals(180.0, status.powerCapacityWatts());
        assertEquals(3, status.sensors().size());
        assertEquals("23 °C", status.sensors().get(0).reading());
        assertEquals("27 %", status.sensors().get(1).reading());
        assertEquals("38 W", status.sensors().get(2).reading());
    }

    @Test
    void parsesHpeExtendedErrorMessage() {
        String err = """
                {
                  "error": {
                    "@Message.ExtendedInfo": [
                      {"MessageId": "iLO.2.15.InvalidCredentials", "Message": "Invalid user name or password."}
                    ]
                  }
                }
                """;
        assertEquals("Invalid user name or password.", RedfishParser.parseErrorMessage(err));
    }

    @Test
    void handlesExternalBrickZeroWattsAndPowerMetricsFallback() throws Exception {
        RedfishParser.ServiceRootInfo root = new RedfishParser.ServiceRootInfo(
                "ProLiant MicroServer Gen10 Plus", "HPE iLO 5", "HPE iLO 5 v3.23", "1.20.0", "ilo.localdomain");

        String sysJson = """
                {
                  "PowerState": "On",
                  "Model": "ProLiant MicroServer Gen10 Plus",
                  "Status": {"HealthRollup": "OK"},
                  "Oem": {"Hpe": {"PostState": "FinishedPost"}}
                }
                """;

        String zeroPowerJson = """
                {
                  "PowerControl": [{"PowerConsumedWatts": 0}],
                  "PowerSupplies": [
                    {"Name": "HpeServerPowerSupply", "LastPowerOutputWatts": 0, "Status": {"State": "Enabled", "Health": "OK"}}
                  ]
                }
                """;

        NasStatus zeroStatus = RedfishParser.parseStatus(root, sysJson, null, zeroPowerJson, Instant.now());
        assertEquals(0.0, zeroStatus.powerConsumedWatts());
        assertEquals("Present (No Wattmeter)", zeroStatus.sensors().get(0).reading());

        String metricsFallbackJson = """
                {
                  "PowerControl": [
                    {"PowerConsumedWatts": 0, "PowerMetrics": {"AverageConsumedWatts": 34}}
                  ],
                  "PowerSupplies": [
                    {"Name": "HpeServerPowerSupply", "LastPowerOutputWatts": 0, "PowerCapacityWatts": 180, "Status": {"State": "Enabled", "Health": "OK"}}
                  ]
                }
                """;

        NasStatus fallbackStatus = RedfishParser.parseStatus(root, sysJson, null, metricsFallbackJson, Instant.now());
        assertEquals(34.0, fallbackStatus.powerConsumedWatts());
        assertEquals("180 W cap", fallbackStatus.sensors().get(0).reading());
    }
}
