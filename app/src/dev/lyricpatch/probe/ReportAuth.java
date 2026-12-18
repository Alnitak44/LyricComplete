package dev.lyricpatch.probe;

import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * HMAC authentication for reports sent to the official Worker.
 *
 * The key is compiled into the public client, so this is an abuse barrier
 * rather than a server secret. Per-request timestamps and nonces prevent
 * captured requests from being replayed.
 */
final class ReportAuth {
    static final String HEADER_KEY_ID = "X-LyricComplete-Key-Id";
    static final String HEADER_TIMESTAMP = "X-LyricComplete-Timestamp";
    static final String HEADER_NONCE = "X-LyricComplete-Nonce";
    static final String HEADER_SIGNATURE = "X-LyricComplete-Signature";

    private static final String KEY_ID = "v1";
    private static final String KEY_HEX =
            "62536d86962640a12b985aa8ba71940e043b9720559699bd32f947aac6179fc8";
    private static final byte[] KEY = decodeHex(KEY_HEX);
    private static final SecureRandom RANDOM = new SecureRandom();

    private ReportAuth() {
    }

    static void applyHeaders(HttpURLConnection connection, URL url, byte[] body) {
        String timestamp = Long.toString(System.currentTimeMillis() / 1000L);
        byte[] nonceBytes = new byte[16];
        RANDOM.nextBytes(nonceBytes);
        String nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(nonceBytes);
        String signature = sign(hostOf(url), KEY_ID, timestamp, nonce, body);

        connection.setRequestProperty(HEADER_KEY_ID, KEY_ID);
        connection.setRequestProperty(HEADER_TIMESTAMP, timestamp);
        connection.setRequestProperty(HEADER_NONCE, nonce);
        connection.setRequestProperty(HEADER_SIGNATURE, signature);
    }

    static String sign(String host, String keyId, String timestamp, String nonce,
                       byte[] body) {
        String canonical = "lc-report-v1\n"
                + "POST\n"
                + "/report\n"
                + host + "\n"
                + keyId + "\n"
                + timestamp + "\n"
                + nonce + "\n"
                + sha256Hex(body);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(KEY, "HmacSHA256"));
            byte[] signature = mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
        } catch (Exception e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    static String sha256Hex(byte[] body) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(body);
            char[] out = new char[digest.length * 2];
            char[] digits = "0123456789abcdef".toCharArray();
            for (int i = 0; i < digest.length; i++) {
                int value = digest[i] & 0xff;
                out[i * 2] = digits[value >>> 4];
                out[i * 2 + 1] = digits[value & 0x0f];
            }
            return new String(out);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    static String hostOf(URL url) {
        String host = url.getHost().toLowerCase(Locale.ROOT);
        int port = url.getPort();
        if (port != -1 && port != url.getDefaultPort()) {
            return host + ":" + port;
        }
        return host;
    }

    private static byte[] decodeHex(String hex) {
        if (hex.length() % 2 != 0) {
            throw new IllegalArgumentException("invalid hex key");
        }
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int high = Character.digit(hex.charAt(i * 2), 16);
            int low = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (high < 0 || low < 0) {
                throw new IllegalArgumentException("invalid hex key");
            }
            out[i] = (byte) ((high << 4) | low);
        }
        return out;
    }
}
