package com.noderings.monitor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BannerSnippetBuilderTest {

    @Test
    void buildsDefaultPortSnippetsWithoutPortParam() {
        BannerSnippetBuilder.Snippets s = BannerSnippetBuilder.build("play.example.com", 25565, "banner", "dark");

        assertEquals("https://noderings.com/game-tools/minecraft-server-status?game=minecraft&host=play.example.com", s.statusPageUrl());
        assertEquals("https://noderings.com/api/game-badge/minecraft/play.example.com.svg?style=banner", s.svgUrl());
        assertEquals("https://noderings.com/api/game-badge/minecraft/play.example.com.png?style=banner", s.pngUrl());
        assertEquals("https://noderings.com/api/game-badge/minecraft/play.example.com.json", s.jsonUrl());
        assertEquals("https://noderings.com/game-tools/widget?game=minecraft&host=play.example.com", s.widgetUrl());
        assertTrue(s.markdown().contains("play.example.com.svg?style=banner"));
        assertTrue(s.html().contains("width=\"468\" height=\"60\""));
        assertTrue(s.iframe().contains("<iframe src=\"https://noderings.com/game-tools/widget?game=minecraft&amp;host=play.example.com\""));
    }

    @Test
    void buildsCustomPortAndFlatStyle() {
        BannerSnippetBuilder.Snippets s = BannerSnippetBuilder.build("203.0.113.10", 25570, "flat", "neon");

        assertEquals("https://noderings.com/game-tools/minecraft-server-status?game=minecraft&host=203.0.113.10&port=25570", s.statusPageUrl());
        assertEquals("https://noderings.com/api/game-badge/minecraft/203.0.113.10.svg?port=25570", s.svgUrl());
        assertEquals("https://noderings.com/api/game-badge/minecraft/203.0.113.10.png?port=25570", s.pngUrl());
        assertEquals("https://noderings.com/api/game-badge/minecraft/203.0.113.10.json?port=25570", s.jsonUrl());
        assertEquals("https://noderings.com/game-tools/widget?game=minecraft&host=203.0.113.10&port=25570&theme=neon", s.widgetUrl());
        assertFalse(s.html().contains("width=\""));
        assertTrue(s.html().contains("height=\"20\""));
    }

    @Test
    void normalizesUnknownStyleAndTheme() {
        assertEquals("banner", BannerSnippetBuilder.normalizeStyle("unknown-style"));
        assertEquals("dark", BannerSnippetBuilder.normalizeWidgetTheme("purple"));
        assertEquals("neon", BannerSnippetBuilder.normalizeStyle("NEON"));
        assertEquals("light", BannerSnippetBuilder.normalizeWidgetTheme("LIGHT"));
    }
}
