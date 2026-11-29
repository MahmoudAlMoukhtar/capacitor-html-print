package io.github.mahmoudalmoukhtar.htmlprint;

import androidx.annotation.Nullable;

/**
 * The options of a call, as {@link PrintSettings} reads them. A value is a String, a Number, a
 * Boolean, another OptionSource (a nested object) or anything else the caller passed; absent and
 * null values read as null. Keeping JSON out of PrintSettings lets its rules run in JVM tests.
 */
interface OptionSource {
    @Nullable
    Object get(String key);

    Iterable<String> keys();
}
