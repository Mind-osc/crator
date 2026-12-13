# Crator — κανόνες R8
# Χωρίς μετονομασία κλάσεων: τα σφάλματα/logs μένουν αναγνώσιμα· κρατάμε όλη τη βελτιστοποίηση
-dontobfuscate
-keepattributes SourceFile,LineNumberTable,*Annotation*

# Η υπηρεσία badges και η activity δηλώνονται στο manifest (τις κρατά και το AAPT, για σιγουριά)
-keep class com.crator.launcher.BadgeService { *; }
-keep class com.crator.launcher.MainActivity { *; }
