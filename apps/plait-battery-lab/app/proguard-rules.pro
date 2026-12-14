# Broker.run calls Shizuku.newProcess by reflection (it is not public API)
-keepclassmembers class rikka.shizuku.Shizuku { *** newProcess(...); }
