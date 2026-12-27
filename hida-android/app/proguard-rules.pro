# App-level R8 rules (release). They are added to proguard-android-optimize.txt and to the
# consumer rules every library ships in its AAR.
#
# What keeps Hida's own code alive without rules here (checked 2026-12-04 with a full
# minifyReleaseWithR8 run):
#  - HidaApplication, MainActivity, the 29 launcher aliases and core.VaultMediaProvider are
#    referenced from the manifest, so aapt2's generated rules keep them.
#  - Hida's Kotlin uses no serialization and no reflection of its own classes. Compose, Navigation,
#    Lifecycle, Coil, Media3, androidx.biometric and androidx.security (Tink) ship consumer rules.
#    BouncyCastle (a plain jar, no rules) is called directly and compiles under R8 without warnings.
#  - LauncherDisguiseBranding (mipmaps) and the UI's Sounds (res/raw) look resources up by name
#    with Resources.getIdentifier. Resource shrinking keeps them through res/raw/keep.xml.

# No native code in the APK. app/build.gradle.kts excludes libandroidx.graphics.path.so, the one
# native library the dependencies bring (androidx.graphics:graphics-path, via Compose UI). It is
# only loaded when a graphics-path PathIterator is created, which Compose does for
# Path.iterator(), PathHitTester, PathEasing, Path.divide() / computeDirection() and Path.toSvg().
# R8 must discard that class; if any code makes it reachable, the release build fails here instead
# of the app crashing with UnsatisfiedLinkError on a phone.
-checkdiscard class androidx.graphics.path.PathIterator
