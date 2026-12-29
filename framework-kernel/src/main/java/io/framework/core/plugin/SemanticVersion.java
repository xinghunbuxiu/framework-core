package io.framework.core.plugin;

import java.math.BigInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record SemanticVersion(
        BigInteger major, BigInteger minor, BigInteger patch, boolean snapshot)
        implements Comparable<SemanticVersion> {

    private static final Pattern FORMAT =
            Pattern.compile("^(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(-SNAPSHOT)?$");

    public static SemanticVersion parse(String value) {
        if (value == null) throw new PluginScanException("Semantic version is required");
        Matcher matcher = FORMAT.matcher(value);
        if (!matcher.matches()) throw new PluginScanException("Invalid semantic version: " + value);
        return new SemanticVersion(
                new BigInteger(matcher.group(1)),
                new BigInteger(matcher.group(2)),
                new BigInteger(matcher.group(3)),
                matcher.group(4) != null);
    }

    @Override
    public int compareTo(SemanticVersion other) {
        int majorOrder = major.compareTo(other.major);
        if (majorOrder != 0) return majorOrder;
        int minorOrder = minor.compareTo(other.minor);
        if (minorOrder != 0) return minorOrder;
        int patchOrder = patch.compareTo(other.patch);
        if (patchOrder != 0) return patchOrder;
        if (snapshot == other.snapshot) return 0;
        return snapshot ? -1 : 1;
    }
}
