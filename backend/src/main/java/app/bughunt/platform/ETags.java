package app.bughunt.platform;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Strong validators derived from content (docs/01-conventions.md section 9), written as the contract's
 * {@code "<digits>"} form: any change of content changes the tag.
 */
public final class ETags {

    private ETags() {
    }

    public static String of(byte[] content) {
        try {
            long fingerprint = ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(content)).getLong();
            return "\"" + Long.toUnsignedString(fingerprint) + "\"";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }

    /** {@code If-None-Match} names this tag, a weak form of it, or {@code *}. */
    public static boolean matches(String ifNoneMatch, String etag) {
        if (ifNoneMatch == null) {
            return false;
        }
        for (String candidate : ifNoneMatch.split(",")) {
            String tag = candidate.strip();
            if (tag.startsWith("W/")) {
                tag = tag.substring(2);
            }
            if (tag.equals("*") || tag.equals(etag)) {
                return true;
            }
        }
        return false;
    }
}
