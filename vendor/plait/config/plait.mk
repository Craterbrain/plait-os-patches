# Everything PlaitOS adds on top of GrapheneOS. Device-independent: a future product only inherits this.
PRODUCT_PACKAGES += \
    AngelLauncher \
    PlaitBroker \
    PlaitBackup \
    LoudnessBoost \
    privapp-permissions-app.loudness \
    privapp-permissions-vibes.launcher.angel \
    PlaitShield \
    PlaitMessaging \
    PlaitCalendar \
    PlaitShares \
    PlaitConnect \
    default-permissions-plait \
    PlaitScan \
    PlaitShizukuPlaceholder \
    LocalSend \
    DAVx5 \
    plait_hosts.rc \
    Updater \
    plait_chargelimit.rc \
    plait_sched.rc \
    plait-tunnels \
    plait-capture

# The system Updater (packages/apps/Updater): GrapheneOS only adds it to official builds. PlaitOS needs it for
# Install update from file; its server checks are off (res/values/config.xml)

# The PlaitOS boot animation (vendor/plait/bootanimation) instead of GrapheneOS's: branding/Android.bp picks it on
# this switch first, so the device makefile's bootanimation_zip.canvas_size (evaluated later) does not matter
$(call soong_config_set_bool,plait,bootanimation,true)

# Framework resources (default wallpaper; long-press power while the screen is off, for the torch): an overlay of its
# own (vendor/plait/overlays/PlaitFrameworkOverlay; why not PRODUCT_PACKAGE_OVERLAYS is in its Android.bp)
PRODUCT_PACKAGES += PlaitFrameworkOverlay
# "Speech Services" instead of "GrapheneOS Speech Services" (the app is a presigned prebuilt)
PRODUCT_PACKAGES += PlaitSpeechServicesOverlay

# DNS blocklist overlay (vendor/plait/hosts): one file type the resolver reads and the broker writes
SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS += vendor/plait/hosts/sepolicy

# Charging limit (vendor/plait/chargelimit): init script writing the charger's stop level, and its property type
SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS += vendor/plait/chargelimit/sepolicy

# Scheduler switch (vendor/plait/sched): CASS on/off and the CPU governor from persist.plait.sched (Battery Lab)
SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS += vendor/plait/sched/sepolicy

# System tunnels (vendor/plait/tunnels): Tailscale and kernel WireGuard beside netd, its own SELinux domain
SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS += vendor/plait/tunnels/sepolicy

# Packet capture (vendor/plait/capture): reads packets for Scan, through Plait Broker, in its own SELinux domain
SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS += vendor/plait/capture/sepolicy

# Framework features ported in frameworks/base (pocket lock's binder service)
SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS += vendor/plait/sepolicy/private

# (The old experimental DataBackup fork, vendor/plait/databackup, is replaced by PlaitBackup above.)

# The broker's daemon comes with PlaitBroker (required: launcher + init service). It runs as uid shell in the shell
# SELinux domain; the broker adds no policy beyond the hosts overlay's file type above.

# The PlaitOS app icons (scripts/stage-app-icons.sh): one static overlay per app with its braided icon
include vendor/plait/icons/icons.mk
