# PhantomPad Android R8 / ProGuard keep rules.
# Goal: keep only reflection/serialization entry points so R8 can shrink unused
# code (especially unused Bouncy Castle packages bundled via Torann).

# --- Torann (0.3.2) reflection used by SecureSession.kt ---
# SecureSession accesses Transport.sendState / Transport.receiveState fields by name
# to manage explicit per-packet nonces for UDP reordering.
-keepclassmembers class com.stonygrey.torann.Transport {
    *** sendState;
    *** receiveState;
}

# SecureSession invokes CipherState's mangled Kotlin ULong setter and AEAD methods
# via Class.forName("com.stonygrey.torann.CipherState").getMethod(...).
-keep class com.stonygrey.torann.CipherState {
    public *** setNonce-VKZWuLQ(long);
    public byte[] encryptWithAd(byte[], byte[]);
    public byte[] decryptWithAd(byte[], byte[]);
}

# --- kotlinx.serialization (layout documents, drafts, and motion config) ---
# Keep Companion.serializer() and generated $serializer classes for @Serializable
# models in core.layout (used by LayoutCodec, LayoutMotionConfig, LayoutDraftStore).
-keep,includedescriptorclasses class io.github.adyan5786.phantompad.core.layout.**$$serializer {
    *;
}
-keepclassmembers class io.github.adyan5786.phantompad.core.layout.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.adyan5786.phantompad.core.layout.** {
    kotlinx.serialization.KSerializer serializer(...);
}
# Keep @Serializable model classes and sealed subtypes so class names / @SerialName
# discriminators remain intact during polymorphic LayoutAction decoding.
-keep @kotlinx.serialization.Serializable class io.github.adyan5786.phantompad.core.layout.** {
    *;
}

# Serialized enum constants referenced by layout JSON/drafts and LayoutMotionConfig.
-keepclassmembers enum io.github.adyan5786.phantompad.core.layout.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum io.github.adyan5786.phantompad.core.input.ResponseCurveType {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum io.github.adyan5786.phantompad.core.input.SliderAxis {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum io.github.adyan5786.phantompad.core.input.StickOriginMode {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum io.github.adyan5786.phantompad.core.input.StickTarget {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum io.github.adyan5786.phantompad.core.input.TriggerMode {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum io.github.adyan5786.phantompad.core.input.TriggerTarget {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum io.github.adyan5786.phantompad.core.motion.GyroMode {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum io.github.adyan5786.phantompad.core.motion.MotionOutput {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum io.github.adyan5786.phantompad.core.motion.TiltAxis {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum io.github.adyan5786.phantompad.core.motion.TiltOutputAxis {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum io.github.adyan5786.phantompad.core.motion.YawSpace {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
