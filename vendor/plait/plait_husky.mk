# PlaitOS for the Pixel 8 Pro: GrapheneOS husky + the PlaitOS additions.
$(call inherit-product, vendor/google_devices/husky/husky.mk)
$(call inherit-product, vendor/plait/config/plait.mk)

# Only the product name changes; device, model and the *_FOR_ATTESTATION values stay husky's.
PRODUCT_NAME := plait_husky

# The PlaitOS boot animation: vendor/plait/config/plait.mk (soong config plait.bootanimation)
