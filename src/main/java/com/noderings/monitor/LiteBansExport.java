package com.noderings.monitor;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Writes the active LiteBans bans to CSV files that a NodeRings ban list imports.
 * It reads through the LiteBans API, so it works with every database LiteBans supports. Blocks: async only.
 */
public final class LiteBansExport {

    /** What one import takes. */
    static final int MAX_ROWS = 5000;
    static final int MAX_BYTES = 2_000_000;
    static final int MAX_REASON_BYTES = 128;
    static final int MAX_EVIDENCE_BYTES = 1500;
    /** Longer bans are written as permanent: NodeRings takes at most ten years. */
    static final long MAX_DAYS = 3640;

    private static final String QUERY = "SELECT uuid, reason, until, active, server_scope, banned_by_name FROM {bans}";
    private static final String HEADER = "player_id,player_name,reason,evidence,expires_at\r\n";
    private static final String FILE_PREFIX = "litebans-";

    /** The part of the LiteBans API this needs. */
    interface Source {
        PreparedStatement prepare(String sql) throws SQLException;

        String playerName(UUID id);
    }

    /** @param until epoch milliseconds, 0 for a permanent ban; scope: the only server it holds on, or empty */
    record Row(UUID id, String name, String reason, String bannedBy, long until, String scope) {}

    /** @param files written files with their number of bans; skipped: bans that name no account, such as IP bans */
    public record Result(Map<Path, Integer> files, int skipped) {
        public int bans() {
            return files.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    private LiteBansExport() {}

    /** Connects to LiteBans through its class loader, so this plugin needs no dependency on it. */
    static Source connect(ClassLoader liteBans) throws ReflectiveOperationException {
        Class<?> type = Class.forName("litebans.api.Database", true, liteBans);
        Object database = type.getMethod("get").invoke(null);
        Method prepare = type.getMethod("prepareStatement", String.class);
        Method name = type.getMethod("getPlayerName", UUID.class);
        return new Source() {
            @Override
            public PreparedStatement prepare(String sql) throws SQLException {
                try {
                    return (PreparedStatement) prepare.invoke(database, sql);
                } catch (InvocationTargetException e) {
                    throw e.getCause() instanceof SQLException sqlError ? sqlError : new SQLException(e.getCause());
                } catch (IllegalAccessException e) {
                    throw new SQLException(e);
                }
            }

            @Override
            public String playerName(UUID id) {
                try {
                    return (String) name.invoke(database, id);
                } catch (ReflectiveOperationException e) {
                    return null; // The name is only shown; the ban goes by UUID.
                }
            }
        };
    }

    public static Result run(ClassLoader liteBans, Path dir) throws ReflectiveOperationException, SQLException, IOException {
        return run(connect(liteBans), dir, System.currentTimeMillis());
    }

    static Result run(Source source, Path dir, long now) throws SQLException, IOException {
        // scope -> player -> ban
        Map<String, Map<UUID, Row>> scopes = new LinkedHashMap<>();
        int skipped = 0;
        try (PreparedStatement statement = source.prepare(QUERY); ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                long until = Math.max(0, rows.getLong("until"));
                if (!rows.getBoolean("active") || (until != 0 && until <= now)) {
                    continue;
                }
                UUID id = uuid(rows.getString("uuid"));
                if (id == null) {
                    skipped++;
                    continue;
                }
                String scope = scope(rows.getString("server_scope"));
                Row row = new Row(id, "", text(rows.getString("reason")), text(rows.getString("banned_by_name")), until, scope);
                scopes.computeIfAbsent(scope, s -> new LinkedHashMap<>()).merge(id, row, LiteBansExport::longer);
            }
        }
        deleteOld(dir);
        Map<Path, Integer> files = new LinkedHashMap<>();
        for (Map.Entry<String, Map<UUID, Row>> scope : scopes.entrySet()) {
            write(source, dir, scope.getKey(), scope.getValue().values(), now, files);
        }
        return new Result(files, skipped);
    }

    private static void write(Source source, Path dir, String scope, Iterable<Row> rows, long now, Map<Path, Integer> files)
            throws IOException {
        String base = FILE_PREFIX + (scope.isEmpty() ? "bans" : "only-" + scope.replaceAll("[^A-Za-z0-9_-]", "_"));
        StringBuilder out = new StringBuilder(HEADER);
        int bytes = HEADER.length();
        int count = 0;
        for (Row row : rows) {
            String line = line(row, source.playerName(row.id()), now);
            int size = line.getBytes(StandardCharsets.UTF_8).length;
            if (count == MAX_ROWS || bytes + size > MAX_BYTES) {
                save(dir, base, out, count, files);
                out = new StringBuilder(HEADER);
                bytes = HEADER.length();
                count = 0;
            }
            out.append(line);
            bytes += size;
            count++;
        }
        save(dir, base, out, count, files);
    }

    private static void save(Path dir, String base, StringBuilder out, int count, Map<Path, Integer> files) throws IOException {
        Files.createDirectories(dir);
        Path file = dir.resolve(base + ".csv");
        for (int part = 2; files.containsKey(file); part++) {
            file = dir.resolve(base + "-" + part + ".csv");
        }
        Files.writeString(file, out);
        files.put(file, count);
    }

    /** Removes the files of an earlier export, so nobody imports a stale part. */
    private static void deleteOld(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return;
        }
        List<Path> old = new ArrayList<>();
        try (DirectoryStream<Path> found = Files.newDirectoryStream(dir, FILE_PREFIX + "*.csv")) {
            found.forEach(old::add);
        }
        for (Path file : old) {
            Files.delete(file);
        }
    }

    static String line(Row row, String name, long now) {
        String reason = clip(row.reason().replaceAll("[\"\\\\;`]", ""), MAX_REASON_BYTES);
        String evidence = "Imported from LiteBans";
        if (!row.bannedBy().isEmpty()) {
            evidence += ", banned by " + row.bannedBy();
        }
        // The short reason is what players see; keep the full one when it had to change.
        if (!reason.equals(row.reason())) {
            evidence += ". Full reason: " + row.reason();
        }
        Instant until = Instant.ofEpochMilli(row.until()).truncatedTo(ChronoUnit.SECONDS);
        boolean permanent = row.until() == 0 || until.isAfter(Instant.ofEpochMilli(now).plus(MAX_DAYS, ChronoUnit.DAYS));
        return String.join(",", row.id().toString(), cell(clip(name == null ? "" : name, 64)), cell(reason),
                cell(clip(evidence, MAX_EVIDENCE_BYTES)), permanent ? "" : until.toString()) + "\r\n";
    }

    private static Row longer(Row a, Row b) {
        if (a.until() == 0) {
            return a;
        }
        return b.until() == 0 || b.until() > a.until() ? b : a;
    }

    private static UUID uuid(String value) {
        if (value == null) {
            return null;
        }
        String hex = value.replace("-", "").toLowerCase(Locale.ROOT);
        if (!hex.matches("[0-9a-f]{32}")) {
            return null; // "#offline#" marks an IP ban without an account
        }
        return UUID.fromString(hex.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5"));
    }

    private static String scope(String value) {
        String scope = value == null ? "" : value.strip();
        return scope.equals("*") ? "" : scope;
    }

    /** One line without colour codes. */
    private static String text(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("(?i)[&\u00a7](?:#[0-9a-f]{6}|[0-9a-fk-orx])", "").replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
    }

    private static String clip(String value, int maxBytes) {
        StringBuilder out = new StringBuilder();
        int bytes = 0;
        for (int c : value.codePoints().toArray()) {
            String s = Character.toString(c);
            bytes += s.getBytes(StandardCharsets.UTF_8).length;
            if (bytes > maxBytes) {
                break;
            }
            out.append(s);
        }
        return out.toString().strip();
    }

    /** A quoted CSV cell. A leading ' keeps spreadsheets from running it as a formula; the import removes it. */
    private static String cell(String value) {
        if (value.isEmpty()) {
            return "";
        }
        String safe = "=+-@'".indexOf(value.charAt(0)) >= 0 ? "'" + value : value;
        return '"' + safe.replace("\"", "\"\"") + '"';
    }
}
