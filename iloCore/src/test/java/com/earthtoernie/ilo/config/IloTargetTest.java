package com.earthtoernie.ilo.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IloTargetTest {

    @Test
    void parsesBareHostnameAndIp() {
        IloTarget host = IloTarget.parse("ilo.localdomain");
        assertEquals("https://ilo.localdomain", host.redfishBaseUrl());
        assertEquals("ilo.localdomain", host.sshHost());
        assertEquals(443, host.httpsPort());

        IloTarget ip = IloTarget.parse("192.168.1.50");
        assertEquals("https://192.168.1.50", ip.redfishBaseUrl());
        assertEquals("192.168.1.50", ip.sshHost());
    }

    @Test
    void normalizesFullUrlsWithPathsPortsAndFragments() {
        IloTarget withPath = IloTarget.parse("https://192.168.1.50/redfish/v1/#/login");
        assertEquals("https://192.168.1.50", withPath.redfishBaseUrl());
        assertEquals("192.168.1.50", withPath.sshHost());
        assertEquals(443, withPath.httpsPort());

        IloTarget customPort = IloTarget.parse("http://ilo.home.lan:8443/json/login_session");
        assertEquals("https://ilo.home.lan:8443", customPort.redfishBaseUrl());
        assertEquals("ilo.home.lan", customPort.sshHost());
        assertEquals(8443, customPort.httpsPort());
    }

    @Test
    void handlesIpv6AndBlankInputs() {
        IloTarget ipv6 = IloTarget.parse("https://[fd00::1234]:8443/");
        assertEquals("https://[fd00::1234]:8443", ipv6.redfishBaseUrl());
        assertEquals("fd00::1234", ipv6.sshHost());

        assertTrue(IloTarget.parse("   ").isEmpty());
        assertTrue(IloTarget.parse(null).isEmpty());
    }
}
