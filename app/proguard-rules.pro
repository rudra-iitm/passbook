# Passbook's own rules for the release build. Libraries bring their own; these cover what they leave out.

# PDFBox reaches for optional pieces that are not shipped (JPEG 2000 decoding, extra BouncyCastle providers).
-dontwarn com.gemalto.jp2.**
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn java.awt.**
# PDFBox loads its font and encoding tables by name.
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }

# Crash reports stay readable: line numbers are kept, file names are not.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
