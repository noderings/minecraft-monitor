package com.noderings.monitor;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PluginConfigTest {

    @Test
    void computesFqdnAndSrvFieldsForSubdomainAndApex() {
        PluginConfig.SrvConfig srv = new PluginConfig.SrvConfig(true, "", 0, 5, 0, "");
        PluginConfig.GeoDnsConfig sub = new PluginConfig.GeoDnsConfig(true, "tok", "org-1", "Example.COM.", "play", 300, 30, srv);

        assertTrue(sub.isConfigured());
        assertEquals("example.com", sub.zone());
        assertEquals("play.example.com", sub.fqdn());
        assertEquals("_minecraft._tcp.play", sub.effectiveSrvRecordName());
        assertEquals("play.example.com.", sub.effectiveSrvTarget());
        assertEquals("0 5 25577 play.example.com.", sub.srvRdata(25577));
        assertEquals(60, sub.syncIntervalSeconds());

        PluginConfig.GeoDnsConfig apex = new PluginConfig.GeoDnsConfig(true, "tok", "", "example.com", "@", 300, 300, srv);
        assertEquals("example.com", apex.fqdn());
        assertEquals("_minecraft._tcp", apex.effectiveSrvRecordName());
        assertEquals("example.com.", apex.effectiveSrvTarget());
    }

    @Test
    void resolvesDisplayHostInExpectedPriorityOrder() {
        PluginConfig.GeoDnsConfig geo = new PluginConfig.GeoDnsConfig(true, "tok", "", "example.com", "play", 300, 300, null);

        PluginConfig withPublic = new PluginConfig("mc.custom.org", 0, null, geo, null, null, List.of());
        assertEquals("mc.custom.org", withPublic.resolveDisplayHost("198.51.100.5"));

        PluginConfig withGeo = new PluginConfig("", 0, null, geo, null, null, List.of());
        assertEquals("play.example.com", withGeo.resolveDisplayHost("198.51.100.5"));

        PluginConfig ipOnly = new PluginConfig("", 0, null, null, null, null, List.of());
        assertEquals("198.51.100.5", ipOnly.resolveDisplayHost("198.51.100.5"));
    }

    @Test
    void validatesIpv4Strictly() {
        assertTrue(PublicIpDetector.isValidIpv4("203.0.113.42"));
        assertTrue(PublicIpDetector.isValidIpv4(" 1.1.1.1\n"));
        assertFalse(PublicIpDetector.isValidIpv4("999.0.0.1"));
        assertFalse(PublicIpDetector.isValidIpv4("not-an-ip"));
        assertFalse(PublicIpDetector.isValidIpv4("2001:db8::1"));
    }
}
