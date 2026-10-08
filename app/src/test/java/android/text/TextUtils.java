package android.text;

/** JVM-only implementation of the string helper Media3 uses to construct track metadata. */
public final class TextUtils {
    private TextUtils() {}

    public static boolean isEmpty(CharSequence value) {
        return value == null || value.length() == 0;
    }
}
