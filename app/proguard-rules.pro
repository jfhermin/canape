# Les modèles sont analysés à la main (JsonElement), aucune règle spéciale requise.
-dontwarn org.slf4j.**

# Achat intégré Amazon (SDK en .jar, chargé par réflexion)
-dontwarn com.amazon.**
-keep class com.amazon.** { *; }
