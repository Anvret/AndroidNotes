# OpenPDF: what it uses for drawing with Java 2D, for complex fonts and for certificates.
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn org.apache.fop.**
-dontwarn com.ibm.icu.**
# Certificates only: PDFs encrypted with them are refused.
-dontwarn org.bouncycastle.**
# JPEG 2000 of PdfBox-Android, optional.
-dontwarn com.gemalto.jp2.**
