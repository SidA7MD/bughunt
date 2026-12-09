package app.bughunt.appconfig;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A semantic version {@code major.minor.patch}, compared numerically ({@code 1.10.0} is above {@code 1.9.0}). */
record AppVersion(int major, int minor, int patch) implements Comparable<AppVersion> {

    private static final Pattern FORM = Pattern.compile("^(\\d{1,6})\\.(\\d{1,6})\\.(\\d{1,6})$");

    /** Returns null when the text is not a semantic version. */
    static AppVersion tryParse(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = FORM.matcher(text);
        if (!m.matches()) {
            return null;
        }
        return new AppVersion(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
    }

    static AppVersion parse(String text) {
        AppVersion version = tryParse(text);
        if (version == null) {
            throw new IllegalArgumentException("Not a semantic version");
        }
        return version;
    }

    @Override
    public int compareTo(AppVersion other) {
        if (major != other.major) {
            return Integer.compare(major, other.major);
        }
        if (minor != other.minor) {
            return Integer.compare(minor, other.minor);
        }
        return Integer.compare(patch, other.patch);
    }
}
