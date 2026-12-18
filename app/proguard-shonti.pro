# ShontiNuvio lite build (-PshontiLite=true): R8 shrinks unused code, but nothing is renamed.
# Existing installs were unshrunk debug builds that saved Gson/JSON with real class and field names,
# so renaming could lose saved settings after the update.
-dontobfuscate

# Shonti layer and Telegram (TDLib JNI calls back into org.drinkless.tdlib by name).
-keep class com.nuvio.tv.shonti.** { *; }
-keep class com.nuvio.tv.features.** { *; }
-keep class org.drinkless.tdlib.** { *; }
-keep class com.nuvio.tv.data.mdblist.** { *; }
-keep class com.nuvio.tv.data.local.** { *; }
-keep class com.nuvio.tv.core.sync.** { *; }

# Native libraries loaded through JNI.
-keep class ai.onnxruntime.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }
-dontwarn org.drinkless.tdlib.**

# Settings hand-over from the old com.nuviodebug.com install (Nuvio RS migration) reads data by name.
-keep class com.nuvio.tv.reshaped.** { *; }
-keep class com.nuvio.tv.ui.reshaped.** { *; }

# Release build (2026-12-12): autosync.58, the first R8 build, installed but did not open on a Hisense TV,
# while emulators opened it. Until a device run proves narrower rules safe, keep every class and member of
# the app itself (names, fields, constructors): Gson/JSON models, reflection, JNI callbacks and the settings
# hand-over then behave exactly as in the unshrunk build. Libraries (Compose, AndroidX, ...) are still shrunk.
-keep class com.nuvio.tv.** { *; }
-keep interface com.nuvio.tv.** { *; }
-keep enum com.nuvio.tv.** { *; }
-keep class com.nuvio.engine.** { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*

# A library bundles its own org.json (json.org), but Android's framework org.json always wins at run time.
# R8 treated the bundled copy as app code and rewrote its methods (e.g. JSONObject.put argument order), so calls
# hit the framework class and threw NoSuchMethodError (Live TV stuck on "Loading channels", builds 181/185).
# Keep the bundled classes untouched so call sites keep the plain signatures the framework has.
-keep class org.json.** { *; }
-keepclassmembers class org.json.** { *; }

# Phone setup of the Home button: adb to this TV itself. libadb finds Conscrypt by name, its pairing calls into
# native code, and BouncyCastle's ciphers are looked up at run time.
-keep class io.github.muntashirakon.** { *; }
-keep class org.conscrypt.** { *; }
-keep class org.bouncycastle.crypto.** { *; }
-dontwarn org.bouncycastle.**
