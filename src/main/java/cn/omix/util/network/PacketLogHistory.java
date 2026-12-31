package cn.omix.util.network;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Non-consuming history for the entire capture. Cursors are scoped to a capture/world, never to a chat drain. */
public final class PacketLogHistory {
    /** Reported to clients as -1 when history has no entry limit. */
    public static final int CAPACITY = -1;
    public static final int PAGE_CONTENT_CHARS = 12_000;
    private List<Logged> entries = new ArrayList<>();
    private String sessionId = UUID.randomUUID().toString();

    public enum Direction { ALL, SENT, RECEIVED }
    public record Logged(long sequence, long timestampMillis, PacketLogBuffer.Entry entry) {}
    public record Stats(String sessionId, int retained, long captured, long overwritten, String latestCursor) {}
    public record Page(Stats stats, List<Logged> entries, String nextCursor, boolean hasMore, long missed) {}

    public synchronized void append(PacketLogBuffer.Entry entry) {
        entries.add(new Logged(entries.size() + 1L, System.currentTimeMillis(), entry));
    }

    public synchronized Stats stats() {
        int count = entries.size();
        return new Stats(sessionId, count, count, 0, cursor(count));
    }

    public synchronized Page read(String cursor, int limit, Direction direction, PacketLogRules rules, boolean details) {
        if (limit < 1 || limit > 50) throw new IllegalArgumentException("limit must be an integer from 1 through 50.");
        int scanned = 0;
        if (cursor != null) {
            int separator = cursor.lastIndexOf(':');
            if (separator < 0 || !sessionId.equals(cursor.substring(0, separator))) {
                throw new IllegalArgumentException("Packet log cursor expired; read without cursor to inspect the current capture.");
            }
            try { scanned = Integer.parseInt(cursor.substring(separator + 1)); }
            catch (NumberFormatException exception) { throw new IllegalArgumentException("Invalid packet log cursor."); }
            if (scanned < 0 || scanned > entries.size()) throw new IllegalArgumentException("Invalid packet log cursor sequence.");
        }
        int characters = 0;
        List<Logged> result = new ArrayList<>();
        // Sequence numbers start at 1, so the cursor is the index of the next record.
        while (scanned < entries.size()) {
            Logged logged = entries.get(scanned);
            var entry = logged.entry();
            boolean matches = (direction == Direction.ALL || entry.sent() == (direction == Direction.SENT))
                    && rules.allows(entry.name());
            int cost = 256 + entry.name().length() + (details ? entry.details().length() : 0);
            if (matches && (result.size() == limit || !result.isEmpty() && characters + cost > PAGE_CONTENT_CHARS)) break;
            scanned++;
            if (matches) {
                result.add(logged);
                characters += cost;
            }
        }
        return new Page(stats(), List.copyOf(result), cursor(scanned), scanned < entries.size(), 0);
    }

    public synchronized void clear() {
        entries = new ArrayList<>();
        sessionId = UUID.randomUUID().toString();
    }

    private String cursor(long sequence) {
        return sessionId + ":" + sequence;
    }
}
