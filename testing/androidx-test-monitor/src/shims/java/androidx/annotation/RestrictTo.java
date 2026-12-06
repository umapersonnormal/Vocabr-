package androidx.annotation;
import java.lang.annotation.*;
/** Minimal stand-in for androidx.annotation (test-only shim; the real artifact is on Google Maven). */
@Retention(RetentionPolicy.CLASS)
public @interface RestrictTo { Scope[] value(); enum Scope { LIBRARY, LIBRARY_GROUP, LIBRARY_GROUP_PREFIX, GROUP_ID, TESTS, SUBCLASSES } }
