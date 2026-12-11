package app.bughunt.platform;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Page cursors (docs/01-conventions.md section 8): opaque, signed by the server, valid 24 hours.
 *
 * <p>A cursor is {@code base64url(expiry || position || mac)}. The MAC also covers a context the caller chooses (the
 * list and the account), so a cursor never works for another list or another account.
 */
@Component
public class Cursors {

    static final Duration VALIDITY = Duration.ofHours(24);
    private static final int MAC_BYTES = 16;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final SecretKeySpec key;
    private final Clock clock;

    Cursors(@Value("${bughunt.platform.cursor-key}") String key, Clock clock) {
        byte[] raw = key == null || key.isBlank() ? new byte[0] : Base64.getDecoder().decode(key.trim());
        if (raw.length != 32) {
            throw new IllegalStateException(
                    "bughunt.platform.cursor-key must be 32 bytes in Base64 (java backend/tools/GenerateKeys.java)");
        }
        this.key = new SecretKeySpec(raw, "HmacSHA256");
        this.clock = clock;
    }

    public String encode(String context, String position) {
        byte[] payload = position.getBytes(StandardCharsets.UTF_8);
        ByteBuffer body = ByteBuffer.allocate(Long.BYTES + payload.length);
        body.putLong(clock.instant().plus(VALIDITY).getEpochSecond()).put(payload);
        byte[] signed = body.array();
        byte[] mac = mac(context, signed);
        return ENCODER.encodeToString(ByteBuffer.allocate(signed.length + MAC_BYTES).put(signed).put(mac).array());
    }

    /** The position, or 400 VALIDATION_FAILED on {@code cursor} when altered, expired or from another list. */
    public String decode(String context, String cursor) {
        byte[] raw;
        try {
            raw = DECODER.decode(cursor);
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
        if (raw.length < Long.BYTES + MAC_BYTES) {
            throw invalid();
        }
        byte[] signed = Arrays.copyOfRange(raw, 0, raw.length - MAC_BYTES);
        byte[] mac = Arrays.copyOfRange(raw, raw.length - MAC_BYTES, raw.length);
        if (!MessageDigest.isEqual(mac, mac(context, signed))) {
            throw invalid();
        }
        ByteBuffer body = ByteBuffer.wrap(signed);
        if (body.getLong() < clock.instant().getEpochSecond()) {
            throw invalid();
        }
        return new String(signed, Long.BYTES, signed.length - Long.BYTES, StandardCharsets.UTF_8);
    }

    private byte[] mac(String context, byte[] signed) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(context.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) 0);
            return Arrays.copyOf(mac.doFinal(signed), MAC_BYTES);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is required by every Java platform", e);
        }
    }

    private static ApiException invalid() {
        return ApiException.withErrors(ErrorCode.VALIDATION_FAILED,
                List.of(new FieldViolation("cursor", FieldErrorCode.INVALID_FORMAT)));
    }
}
