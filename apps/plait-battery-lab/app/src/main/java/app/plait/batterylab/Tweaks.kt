package app.plait.batterylab

import android.content.Intent
import android.provider.Settings

/** How much a change is expected to save, from the dossier (~/pixel8pro-battery). */
enum class Gain(val label: String) { Small("Small"), Medium("Medium"), Large("Large") }

/** What it can break. */
enum class Risk(val label: String) { None("No risk"), Low("Low risk"), Medium("Medium risk"), High("High risk") }

/** How sure the dossier is: read in source, plausible but untested, or reported by users. */
enum class Source(val label: String) { Verified("Verified in source"), Experimental("Experimental"), Community("Community report") }

/** How a change gets onto the phone: the badge on its card. */
enum class Path(val badge: String, val explain: String) {
    Now("Now", "Battery Lab switches it at once through Plait Broker. No reboot. The broker asks once per setting."),
    Settings("In Settings", "The broker never lets apps change it (lock screen and Doze display settings). Battery Lab opens the screen; you flip it."),
    Gated("Now, Gated", "Changes at once, but device_config is one of the broker's Gated functions: switch Gated functions on in the broker first, and it asks each time."),
    Rom("ROM build", "A kernel or vendor value only init (or root) can write. Tick it and send the list: it goes into the next PlaitOS build and takes effect after the OTA's reboot."),
    Kernel("Kernel build", "Needs the kernel rebuilt from source (GrapheneOS ships husky's kernel prebuilt). A separate, bigger project."),
    NotHere("Not on PlaitOS", "A Pixel or Google feature GrapheneOS doesn't have, so there is nothing to change."),
}

/** One Android setting the broker can write, and the value that means "on" for this change. */
data class SettingKey(val namespace: String, val key: String, val on: String, val offFallback: String)

sealed interface How {
    val path: Path

    /** A setting switched through the broker; the previous value is kept to put it back. */
    data class Setting(val keys: List<SettingKey>) : How { override val path = Path.Now }

    /** A command pair through the broker; [read] tells whether it is on now. */
    data class Command(
        val apply: List<String>,
        val revert: List<String>,
        val read: List<String>,
        val isOn: (String) -> Boolean,
    ) : How { override val path = Path.Now }

    /** device_config values (Doze); put back by deleting them, which restores Android's defaults. */
    data class DeviceConfig(val namespace: String, val values: List<Pair<String, String>>) : How { override val path = Path.Gated }

    /** A system screen to open; [read] shows its current state when the broker can read it. */
    data class OpenSettings(val action: String, val fallback: String = Settings.ACTION_SETTINGS, val read: List<String>? = null, val readLabel: ((String) -> String)? = null) : How {
        override val path = Path.Settings
        fun intent() = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        fun fallbackIntent() = Intent(fallback).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** A ROM change: what to read on the phone now, the stock value and what the ROM would set. */
    data class Rom(val reads: List<Reading>, val change: String) : How { override val path = Path.Rom }

    data class Kernel(val change: String) : How { override val path = Path.Kernel }

    data class NotHere(val why: String) : How { override val path = Path.NotHere }

    /** Several "Now" changes switched together, by id; on when all of them are. */
    data class Group(val members: List<String>) : How { override val path = Path.Now }
}

/** A value read from the phone for a ROM item: [cmd] through the broker, compared with stock and the target. */
data class Reading(val label: String, val cmd: List<String>, val stock: String?, val target: String)

data class Tweak(
    val id: String,
    val title: String,
    val why: String,
    val gain: Gain,
    val risk: Risk,
    val source: Source,
    val how: How,
    /** Dossier chapter, for the details. */
    val chapter: String,
)

private fun cat(path: String) = listOf("cat", path)
private fun prop(name: String) = listOf("getprop", name)

/**
 * The dossier's changes, sorted by how they reach PlaitOS. The ranking and claims are the dossier's; the paths and stock
 * values were checked against this ROM's tree (GrapheneOS 2026100600, husky vendor CP3A.261005.005): for example stock
 * init.zuma.rc sets down_rate_limit_us 5000/20000/20000 and pmu_poll_time 10, and does NOT switch MGLRU off.
 */
val TWEAKS: List<Tweak> = listOf(
    // ---------------------------------------------------------------- now, through the broker
    Tweak(
        "eco", "Eco mode",
        "Never the big core, and the screen capped at 60 Hz. The app on screen gets the little and mid cores; everything else, including music with the screen off, stays on the little cores. The panel still drops below 60 Hz by itself on still content.",
        Gain.Medium, Risk.Low, Source.Experimental,
        How.Group(listOf("little_cores", "refresh_60")), "5.1",
    ),
    // PlaitOS's ROM (vendor/plait/sched) writes the cpusets from persist.plait.eco; the broker can read them.
    Tweak(
        "little_cores", "No big core; little cores off screen",
        "The app on screen runs on the little and mid cores (CPUs 0-7), never the Cortex-X3. Foreground services and most system work run on the four little cores. With the screen off, Android moves the app you were using to the little cores by itself.",
        Gain.Medium, Risk.Low, Source.Experimental,
        How.Command(
            apply = listOf("setprop", "persist.plait.eco", "1"),
            revert = listOf("setprop", "persist.plait.eco", "0"),
            read = cat("/dev/cpuset/top-app/cpus"),
            isOn = { it.trim() == "0-7" },
        ), "4.1",
    ),
    Tweak(
        "wifi_scan_always", "Wi-Fi scanning off",
        "Stops Wi-Fi scanning for location while Wi-Fi is off. One of the idle wake paths (Broadcom PCIe host wake) the dossier ranks above CPU tuning.",
        Gain.Medium, Risk.None, Source.Verified,
        How.Setting(listOf(SettingKey("global", "wifi_scan_always_enabled", "0", "1"))), "6.1",
    ),
    Tweak(
        "ble_scan_always", "Bluetooth scanning off",
        "Stops Bluetooth LE scanning for location while Bluetooth is off. Continuous BLE scanning shows up even with location off.",
        Gain.Medium, Risk.None, Source.Verified,
        How.Setting(listOf(SettingKey("global", "ble_scan_always_enabled", "0", "1"))), "6.3",
    ),
    Tweak(
        "mobile_data_always_on", "Mobile data not always active",
        "Lets the modem rest while you are on Wi-Fi instead of keeping a data link up for fast switching. The Exynos 5300 is power-hungry when it stays registered and active.",
        Gain.Medium, Risk.Low, Source.Verified,
        How.Setting(listOf(SettingKey("global", "mobile_data_always_on", "0", "1"))), "6.2",
    ),
    Tweak(
        "refresh_60", "Cap the screen at 60 Hz",
        "Turns Smooth Display off: the panel stays at 60 Hz or below instead of rising to 120 Hz on touch and scroll. Screen-on savings only.",
        Gain.Medium, Risk.None, Source.Verified,
        // Only the peak: a 60 Hz minimum would stop the LTPO panel dropping below 60 Hz on still content
        How.Setting(listOf(SettingKey("system", "peak_refresh_rate", "60.0", "120.0"))), "5.1",
    ),
    Tweak(
        "battery_saver", "Battery Saver",
        "Android's own saver: limits background work, location and some visual effects. A baseline to compare the other changes against.",
        Gain.Large, Risk.Low, Source.Verified,
        How.Command(
            apply = listOf("cmd", "power", "set-mode", "1"),
            revert = listOf("cmd", "power", "set-mode", "0"),
            read = listOf("settings", "get", "global", "low_power"),
            isOn = { it.trim() == "1" },
        ), "7.3",
    ),
    Tweak(
        "dark_theme", "Dark theme",
        "Dark pixels are off on OLED, so dark screens draw less. Screen-on savings only; size depends on what you look at.",
        Gain.Small, Risk.None, Source.Verified,
        How.Command(
            apply = listOf("cmd", "uimode", "night", "yes"),
            revert = listOf("cmd", "uimode", "night", "no"),
            read = listOf("cmd", "uimode", "night"),
            isOn = { it.contains("yes") },
        ), "5.4",
    ),
    Tweak(
        "screen_timeout", "Screen off after 30 seconds",
        "Less time with the panel lit after you put the phone down.",
        Gain.Small, Risk.None, Source.Verified,
        How.Setting(listOf(SettingKey("system", "screen_off_timeout", "30000", "60000"))), "5.4",
    ),
    Tweak(
        "wifi_wakeup", "Don't turn Wi-Fi on automatically",
        "Stops Wi-Fi switching itself back on near saved networks, which scans in the background.",
        Gain.Small, Risk.None, Source.Community,
        How.Setting(listOf(SettingKey("global", "wifi_wakeup_enabled", "0", "1"))), "6.1",
    ),

    // ---------------------------------------------------------------- Doze, behind the broker's gate
    Tweak(
        "doze_aggressive", "Shorter Doze timings",
        "Enters light and deep Doze sooner and stays longer between maintenance windows. Test notifications, calls and alarms afterwards: late messages are the usual cost.",
        Gain.Medium, Risk.Medium, Source.Experimental,
        How.DeviceConfig("device_idle", listOf(
            "light_after_inactive_to" to "30000",
            "light_idle_to" to "300000",
            "light_idle_factor" to "2",
            "light_max_idle_to" to "900000",
            "idle_after_inactive_to" to "900000",
            "idle_to" to "1800000",
            "max_idle_to" to "21600000",
            "idle_factor" to "2",
        )), "7.1",
    ),

    // ---------------------------------------------------------------- Android's own screens
    Tweak(
        "lte_only", "Prefer LTE (5G off)",
        "In weak or middling 5G coverage the modem works hard to hold NR. A 4G-only profile can be the biggest idle win on this phone. In SIM settings: Preferred network type, LTE.",
        Gain.Large, Risk.Low, Source.Community,
        How.OpenSettings("android.settings.NETWORK_OPERATOR_SETTINGS", Settings.ACTION_WIRELESS_SETTINGS), "6.2",
    ),
    Tweak(
        "aod_off", "Always-on display off",
        "AOD keeps part of the panel lit and the display and sensor paths awake: about 0.5–1 % an hour. Lock screen settings: Always show time and info.",
        Gain.Medium, Risk.None, Source.Verified,
        How.OpenSettings(
            "android.settings.LOCK_SCREEN_SETTINGS", Settings.ACTION_DISPLAY_SETTINGS,
            read = listOf("settings", "get", "secure", "doze_always_on"),
            readLabel = { if (it.trim() == "1") "On now" else "Off now" },
        ), "5.3",
    ),
    Tweak(
        "wake_gestures", "Lift and tap to wake off",
        "The wake gestures keep a sensor path listening. Lock screen settings: Lift to check phone, Tap to check phone.",
        Gain.Small, Risk.None, Source.Experimental,
        How.OpenSettings("android.settings.LOCK_SCREEN_SETTINGS", Settings.ACTION_DISPLAY_SETTINGS), "7.4",
    ),
    Tweak(
        "location_off", "Location off when not needed",
        "Apps using location keep GPS, Wi-Fi and cell scanning busy.",
        Gain.Medium, Risk.None, Source.Verified,
        How.OpenSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS), "6.1",
    ),
    Tweak(
        "nfc_off", "NFC off",
        "NFC polls for tags while the screen is on. Small, but free if you don't tap to pay.",
        Gain.Small, Risk.None, Source.Community,
        How.OpenSettings(Settings.ACTION_NFC_SETTINGS), "6.4",
    ),
    Tweak(
        "charge_limit", "Charge limit 80 %",
        "Battery health rather than drain: less time at full charge slows wear. PlaitOS has its own charging limit in Settings > Battery.",
        Gain.Small, Risk.None, Source.Verified,
        How.OpenSettings(Intent.ACTION_POWER_USAGE_SUMMARY, Settings.ACTION_SETTINGS), "8.2",
    ),

    // ---------------------------------------------------------------- the next ROM build
    Tweak(
        "rate_limit", "CPU slows down sooner (mid and big cores)",
        "Already better than the dossier's target: the Power HAL keeps down_rate_limit_us at 500 µs at rest and raises it to 20 ms only for launches, display changes and the camera (powerhint.json). Writing 5000 would make it worse.",
        Gain.Small, Risk.None, Source.Verified,
        How.Rom(listOf(
            Reading("Mid cores (cpu4)", cat("/sys/devices/system/cpu/cpu4/cpufreq/sched_pixel/down_rate_limit_us"), "500", "500"),
            Reading("Big core (cpu8)", cat("/sys/devices/system/cpu/cpu8/cpufreq/sched_pixel/down_rate_limit_us"), "500", "500"),
        ), "Nothing to change: stock already does this (checked 2026-11-28)."), "1",
    ),
    Tweak(
        "pmu_limiter", "PMU frequency limiter",
        "sched_pixel can cap clocks when the performance counters show the core is stalled on memory (no gain from a higher clock). Stock sets the poll time but leaves it off.",
        Gain.Medium, Risk.Medium, Source.Experimental,
        How.Rom(listOf(
            Reading("pmu_poll_enable", cat("/proc/vendor_sched/pmu_poll_enable"), "0", "1"),
            Reading("pmu_poll_time", cat("/proc/vendor_sched/pmu_poll_time"), "10", "10"),
        ), "Init writes 1 to /proc/vendor_sched/pmu_poll_enable at boot."), "1",
    ),
    Tweak(
        "lazy_rcu", "Lazy RCU",
        "Batches the kernel's RCU callbacks so idle CPUs wake less often. Already on: husky's stock boot parameters include rcutree.enable_rcu_lazy (the dossier missed it). The parameter file just isn't readable without root.",
        Gain.Small, Risk.None, Source.Verified,
        How.Rom(emptyList(), "Nothing to change: stock already does this (checked 2026-11-28)."), "2.1",
    ),
    Tweak(
        "mglru", "Multi-gen LRU memory reclaim",
        "Smarter page reclaim: less kswapd CPU and fewer app kills. Already fully on: 0x0003 is everything arm64 supports (the third bit, non-leaf young, needs x86 hardware), so 0x0007 can't be set here.",
        Gain.Small, Risk.None, Source.Verified,
        How.Rom(listOf(
            Reading("lru_gen/enabled", cat("/sys/kernel/mm/lru_gen/enabled"), "0x0003", "0x0003"),
        ), "Nothing to change: stock already does this (checked 2026-11-28)."), "2.2",
    ),
    Tweak(
        "gpu_floors", "Drop GPU frequency floors outside the camera",
        "The Power HAL raises the GPU's minimum clock for launches and \"expensive rendering\" hints. Removing the non-camera floors and slowing GPU DVFS a little trims screen-on power.",
        Gain.Medium, Risk.Medium, Source.Experimental,
        How.Rom(listOf(
            Reading("hint_min_freq", cat("/sys/devices/platform/1f000000.mali/hint_min_freq"), null, "0"),
            Reading("dvfs_period", cat("/sys/devices/platform/1f000000.mali/dvfs_period"), null, "20"),
        ), "Edit the vendor powerhint.json (delete non-camera GPUMinFreq actions) and write dvfs_period 20 at boot."), "4.1",
    ),
    Tweak(
        "launch_boost", "Smaller launch and touch boosts",
        "powerhint.json pins clocks high for app launches and touches. Shorter, lower boosts (uclamp 512 for 2 s) save power for a small launch-time cost.",
        Gain.Medium, Risk.Medium, Source.Experimental,
        How.Rom(emptyList(), "Merge LAUNCH/touch edits into the vendor powerhint.json, keeping every required field (the HAL drops the whole file if one is missing)."), "3",
    ),
    Tweak(
        "adpf", "Lower ADPF boost targets",
        "The 60/90/120 fps ADPF profiles start rendering threads at high uclamp and boost the GPU. Lower starting points (UclampMin_Init 160, no GPU boost) save power while scrolling.",
        Gain.Medium, Risk.Medium, Source.Experimental,
        How.Rom(emptyList(), "Change the REFRESH_*FPS AdpfConfig entries in powerhint.json."), "3",
    ),
    Tweak(
        "sf_timers", "Drop to 60 Hz sooner after touch",
        "SurfaceFlinger keeps the peak rate 200 ms after each touch; 120 ms, and a shorter idle timer, let it fall back sooner.",
        Gain.Small, Risk.Low, Source.Verified,
        How.Rom(listOf(
            Reading("set_touch_timer_ms", prop("ro.surface_flinger.set_touch_timer_ms"), "200", "120"),
            Reading("set_idle_timer_ms", prop("ro.surface_flinger.set_idle_timer_ms"), null, "1000"),
        ), "Set ro.surface_flinger.set_touch_timer_ms=120 and set_idle_timer_ms=1000 in the build."), "5.2",
    ),
    Tweak(
        "saver_60hz", "Battery Saver caps 60 Hz",
        "Make Battery Saver also cap the refresh rate, so one switch does both.",
        Gain.Small, Risk.None, Source.Experimental,
        How.Rom(emptyList(), "A PlaitOS framework change: Battery Saver applies a 60 Hz cap while on."), "5.1",
    ),
    Tweak(
        "debug_stats", "Kernel statistics off",
        "Scheduler and block-device statistics cost a little on every context switch and I/O.",
        Gain.Small, Risk.None, Source.Verified,
        How.Rom(listOf(
            Reading("sched_schedstats", cat("/proc/sys/kernel/sched_schedstats"), null, "0"),
            Reading("sda iostats", cat("/sys/block/sda/queue/iostats"), "1", "0"),
        ), "Init writes 0 to both at boot."), "1",
    ),
    Tweak(
        "aod_default", "AOD off by default",
        "Ship PlaitOS with Always-on display off (users can still turn it on).",
        Gain.Medium, Risk.None, Source.Verified,
        How.Rom(emptyList(), "A settings default overlay: doze_always_on false."), "5.3",
    ),

    // ---------------------------------------------------------------- the kernel
    // PlaitOS's kernel builds CASS in behind /proc/sys/kernel/sched_cass; init (vendor/plait/sched) applies
    // persist.plait.sched, so the choice survives reboots. Both read the kernel, not the property.
    Tweak(
        "sultan", "CASS scheduler",
        "Sultan's Capacity Aware Superset Scheduler picks the CPU for each wakeup instead of the Pixel scheduler, spreading load by relative use so every core runs at its lowest needed speed. sched_pixel stays the CPU governor.",
        Gain.Large, Risk.Medium, Source.Community,
        How.Command(
            apply = listOf("setprop", "persist.plait.sched", "cass"),
            revert = listOf("setprop", "persist.plait.sched", "stock"),
            read = cat("/proc/sys/kernel/sched_cass"),
            isOn = { it.trim() == "1" },
        ), "9.1",
    ),
    Tweak(
        "sultan_schedutil", "CASS with schedutil (Sultan's setup)",
        "CASS plus the mainline schedutil governor, as Sultan runs it. The Power HAL's sched_pixel boost tunings stop applying; uclamp boosts still work. Switching it off keeps CASS with sched_pixel.",
        Gain.Large, Risk.Medium, Source.Community,
        How.Command(
            apply = listOf("setprop", "persist.plait.sched", "cass_schedutil"),
            revert = listOf("setprop", "persist.plait.sched", "cass"),
            read = cat("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor"),
            isOn = { it.trim() == "schedutil" },
        ), "9.1",
    ),
    Tweak(
        "tensor_aio", "Tensor AIO: RAM and L3 clock down faster",
        "A custom devfreq driver for memory and L3 that drops their clocks sooner and allows lower RAM frequencies more often. The community's biggest claimed screen-on win.",
        Gain.Large, Risk.Medium, Source.Community,
        How.Kernel("Port Sultan's Tensor AIO devfreq driver."), "4.2",
    ),
    Tweak(
        "wifi_driver", "Broadcom Wi-Fi driver power fixes",
        "Sultan's bcm4398 patches: the Wi-Fi wake lock after each host wake drops from 500 to 100 ms, no extra wake lock on every unlock, the packet thread kept off the X3, plus leak and out-of-bounds fixes. How much it saves depends on how often Wi-Fi wakes the phone: see Wakeups on the Drain tab.",
        Gain.Medium, Risk.Low, Source.Community,
        How.Kernel("A full kernel build: GrapheneOS signs modules with a throwaway per-build key and builds with RANDSTRUCT, so a rebuilt bcmdhd4398.ko can't be swapped into the stock kernel."), "9.1",
    ),
    Tweak(
        "x3_power", "Cortex-X3 power reduction",
        "Sultan's change: lower X3 power without a measured performance drop, and a scheduler that uses the X3 more carefully.",
        Gain.Medium, Risk.Low, Source.Community,
        How.Kernel("Part of Sultan's patch set."), "9.1",
    ),

    // ---------------------------------------------------------------- nothing to change here
    Tweak(
        "now_playing", "Now Playing off",
        "Pixel's song recognition listens all the time on stock Pixel software.",
        Gain.Small, Risk.None, Source.Verified,
        How.NotHere("Now Playing is a Pixel app GrapheneOS doesn't include."), "5.3",
    ),
    Tweak(
        "adaptive_connectivity", "Adaptive Connectivity",
        "On stock Pixels it switches to mobile data when Wi-Fi looks weak, keeping the modem hot.",
        Gain.Small, Risk.None, Source.Community,
        How.NotHere("A Google service GrapheneOS doesn't include."), "6.2",
    ),
)
