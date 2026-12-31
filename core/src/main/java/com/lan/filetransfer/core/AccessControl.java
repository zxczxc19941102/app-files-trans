package com.lan.filetransfer.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Optional LAN pairing; short pairing codes only create cookie sessions and are rate limited. */
public final class AccessControl {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long SESSION_TTL_MS = 12L * 60 * 60 * 1000;
    private static final long PAIR_WINDOW_MS = 60_000;
    private static final long PAIR_LOCK_MS = 60_000;
    private static final int MAX_PAIR_FAILURES = 5;

    private final java.util.function.LongSupplier clock;
    private final Map<String, Long> sessions = new HashMap<>();
    private final Map<String, PairAttempts> attemptsByAddress = new HashMap<>();
    private String pairingCode = "";
    private String revision = UUID.randomUUID().toString();

    public AccessControl() {
        this(System::currentTimeMillis);
    }

    AccessControl(java.util.function.LongSupplier clock) {
        this.clock = clock;
    }

    /** Creates a cryptographically random session secret; this is not the user-entered pairing code. */
    public static String newToken() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Creates a zero-padded four-digit code for the local pairing screen. */
    public static String newPairingCode() {
        return String.format(Locale.ROOT, "%04d", RANDOM.nextInt(10_000));
    }

    public static boolean isPairingCode(String value) {
        if (value == null || value.length() != 4) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            if (value.charAt(index) < '0' || value.charAt(index) > '9') {
                return false;
            }
        }
        return true;
    }

    public synchronized void configure(String code) {
        configure(code, pairingCode.equals(code == null ? "" : code) ? revision : UUID.randomUUID().toString());
    }

    /** Restores a persisted authorization generation so web sessions detect service restarts reliably. */
    public synchronized void configure(String code, String generation) {
        String next = code == null ? "" : code;
        String nextRevision = generation == null || generation.isEmpty() ? UUID.randomUUID().toString() : generation;
        if (pairingCode.equals(next) && revision.equals(nextRevision)) return;
        pairingCode = next;
        revision = nextRevision;
        sessions.clear();
        attemptsByAddress.clear();
    }

    /** Opaque public generation used by already-open pages to detect revoked pairing sessions. */
    public synchronized String revision() {
        return revision;
    }

    public synchronized boolean enabled() {
        return !pairingCode.isEmpty();
    }

    /** The short pairing code itself is never accepted as a bearer credential. */
    public synchronized boolean allowed(String ignoredAuthorizationHeader, String cookie) {
        if (!enabled()) {
            return true;
        }
        if (cookie == null) {
            return false;
        }
        long now = clock.getAsLong();
        for (String item : cookie.split(";")) {
            String[] pair = item.trim().split("=", 2);
            if (pair.length == 2 && pair[0].equals("lan_session")) {
                Long expiry = sessions.get(pair[1]);
                return expiry != null && expiry > now;
            }
        }
        return false;
    }

    public synchronized String pair(String provided) throws ApiException {
        return pair(provided, "unknown");
    }

    public synchronized String pair(String provided, String remoteAddress) throws ApiException {
        if (!enabled()) {
            throw new ApiException(409, "AUTH_DISABLED", "手机未启用访问授权");
        }
        long now = clock.getAsLong();
        prune(now);
        String address = remoteAddress == null || remoteAddress.isEmpty() ? "unknown" : remoteAddress;
        PairAttempts attempts = attemptsByAddress.computeIfAbsent(address, unused -> new PairAttempts(now));
        if (now < attempts.blockedUntil) {
            throw new ApiException(429, "PAIRING_RATE_LIMIT", "尝试次数过多，请一分钟后重试");
        }
        if (now - attempts.windowStartedAt >= PAIR_WINDOW_MS) {
            attempts.windowStartedAt = now;
            attempts.failures = 0;
        }
        if (!isPairingCode(provided) || !equal(pairingCode, provided)) {
            attempts.failures++;
            if (attempts.failures >= MAX_PAIR_FAILURES) {
                attempts.blockedUntil = now + PAIR_LOCK_MS;
                throw new ApiException(429, "PAIRING_RATE_LIMIT", "尝试次数过多，请一分钟后重试");
            }
            throw new ApiException(401, "PAIRING_FAILED", "配对码无效或已更换");
        }
        attemptsByAddress.remove(address);
        String session = newToken();
        sessions.put(session, now + SESSION_TTL_MS);
        return "lan_session=" + session + "; HttpOnly; SameSite=Strict; Path=/; Max-Age=43200";
    }

    private void prune(long now) {
        sessions.values().removeIf(expiry -> expiry <= now);
        Iterator<Map.Entry<String, PairAttempts>> iterator = attemptsByAddress.entrySet().iterator();
        while (iterator.hasNext()) {
            PairAttempts attempts = iterator.next().getValue();
            if (now - attempts.windowStartedAt > PAIR_WINDOW_MS * 2 && now >= attempts.blockedUntil) {
                iterator.remove();
            }
        }
        // A LAN may have many transient clients; keep failed-attempt bookkeeping bounded.
        while (attemptsByAddress.size() > 1024) {
            attemptsByAddress.remove(attemptsByAddress.keySet().iterator().next());
        }
    }

    private static boolean equal(String first, String second) {
        return MessageDigest.isEqual(first.getBytes(StandardCharsets.UTF_8), second.getBytes(StandardCharsets.UTF_8));
    }

    private static final class PairAttempts {
        long windowStartedAt;
        long blockedUntil;
        int failures;

        PairAttempts(long now) {
            windowStartedAt = now;
        }
    }
}
