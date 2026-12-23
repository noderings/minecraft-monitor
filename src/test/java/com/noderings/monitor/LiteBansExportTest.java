package com.noderings.monitor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LiteBansExportTest {

    private static final String JOE = "069a79f4-44e9-4726-a5be-fca90e38aaf5";
    private static final String ANN = "853c80ef-3c37-49fd-aa49-938b674adae6";
    private static final long NOW = 1_800_000_000_000L;
    private static final long DAY = 86_400_000L;

    @TempDir
    Path dir;
    private Connection db;

    @BeforeEach
    void open() throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        db.createStatement().execute("CREATE TABLE litebans_bans (id INTEGER PRIMARY KEY, uuid VARCHAR(36), ip VARCHAR(45), "
                + "reason VARCHAR(2048), banned_by_name VARCHAR(128), until BIGINT, server_scope VARCHAR(32), ipban BIT, active BIT)");
    }

    @AfterEach
    void close() throws SQLException {
        db.close();
    }

    private void ban(String uuid, String reason, long until, String scope, boolean active) throws SQLException {
        try (PreparedStatement s = db.prepareStatement("INSERT INTO litebans_bans (uuid, ip, reason, banned_by_name, until, server_scope, ipban, active) "
                + "VALUES (?, '203.0.113.9', ?, 'Mod', ?, ?, 0, ?)")) {
            s.setString(1, uuid);
            s.setString(2, reason);
            s.setLong(3, until);
            s.setString(4, scope);
            s.setBoolean(5, active);
            s.execute();
        }
    }

    private LiteBansExport.Result export() throws Exception {
        return LiteBansExport.run(new LiteBansExport.Source() {
            @Override
            public PreparedStatement prepare(String sql) throws SQLException {
                return db.prepareStatement(sql.replace("{bans}", "litebans_bans"));
            }

            @Override
            public String playerName(UUID id) {
                return id.toString().equals(JOE) ? "Joe" : null;
            }
        }, dir, NOW);
    }

    @Test
    void exportsActiveBansOnly() throws Exception {
        ban(JOE, "&cGriefing; \"spawn\"", NOW + DAY, "*", true);
        ban(ANN, "=cheats", -1, null, true);
        ban("11111111-1111-1111-1111-111111111111", "lifted", -1, "*", false);
        ban("22222222-2222-2222-2222-222222222222", "over", NOW - 1, "*", true);
        ban("#offline#", "ip only", -1, "*", true);
        LiteBansExport.Result result = export();
        assertEquals(1, result.skipped());
        assertEquals(2, result.bans());
        String csv = Files.readString(dir.resolve("litebans-bans.csv"));
        assertEquals(List.of(
                "player_id,player_name,reason,evidence,expires_at",
                JOE + ",\"Joe\",\"Griefing spawn\",\"Imported from LiteBans, banned by Mod. Full reason: Griefing; \"\"spawn\"\"\",2027-01-16T08:00:00Z",
                ANN + ",,\"'=cheats\",\"Imported from LiteBans, banned by Mod\","), csv.lines().toList());
        assertFalse(csv.contains("203.0.113"), "no IP addresses");
    }

    @Test
    void keepsTheLongestBanAndSplitsServers() throws Exception {
        ban(JOE, "short", NOW + DAY, "*", true);
        ban(JOE, "forever", 0, "*", true);
        ban(JOE, "long", NOW + 2 * DAY, "*", true);
        ban(ANN, "there", NOW + 20_000 * DAY, "sky/block", true);
        LiteBansExport.Result result = export();
        assertEquals(2, result.files().size());
        assertTrue(Files.readString(dir.resolve("litebans-bans.csv")).contains("\"forever\""));
        assertTrue(Files.readString(dir.resolve("litebans-only-sky_block.csv")).endsWith("banned by Mod\",\r\n"), "too long: permanent");
    }

    @Test
    void splitsBigListsAndRemovesOldFiles() throws Exception {
        db.setAutoCommit(false);
        for (int i = 0; i < LiteBansExport.MAX_ROWS + 1; i++) {
            ban(new UUID(1, i).toString(), "x", -1, "*", true);
        }
        db.commit();
        assertEquals(List.of(LiteBansExport.MAX_ROWS, 1), List.copyOf(export().files().values()));
        assertTrue(Files.exists(dir.resolve("litebans-bans-2.csv")));
        db.createStatement().execute("DELETE FROM litebans_bans");
        db.commit();
        assertEquals(0, export().bans());
        assertFalse(Files.exists(dir.resolve("litebans-bans.csv")));
    }

    @Test
    void clipsReasonsByBytes() {
        LiteBansExport.Row row = new LiteBansExport.Row(UUID.fromString(JOE), "", "é".repeat(100), "", 0, "");
        String line = LiteBansExport.line(row, "Joe", NOW);
        assertTrue(line.contains("\"" + "é".repeat(64) + "\""));
        assertTrue(line.contains("Full reason: " + "é".repeat(100)));
    }
}
