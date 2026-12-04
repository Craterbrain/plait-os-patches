# Sourced by lunch (envsetup.sh maybe_source_extra_commands), which looks values up by product name:
# give plait_husky the per-product values adevtool generated for husky.
source vendor/google_devices/husky/cmds-for-envsetup.sh
export BUILD_ID_plait_husky="$BUILD_ID_husky"
unset PLATFORM_SECURITY_PATCH_plait_husky
