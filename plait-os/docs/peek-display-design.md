# Peek Display (Motorola-style always-on display)

PlaitOS's own version of Moto Display / Peek Display. No current open-source adaptation exists for Android 17. The older ones, Paranoid Android "Peek" (2014, KitKat framework code), its app port NotificationPeekPort, and AcDisplay (GPL-2.0, so it can't go into Apache-licensed frameworks/base), are too old to carry over. This is new code built on GrapheneOS's ambient display (SystemUI doze), which already handles the hard parts: low-power screen, pulses and the lock state.

Comment on any item below. Everything is behind one switch, `plait_peek_display` (off by default = stock AOD).

## What you see

- [ ] **Screen off, new notification:** the screen wakes dimly for about 10 seconds (a "pulse") and shows the **clock, day and date, and a row of app icons** for unseen notifications, centred, nothing else. No notification card, so nothing private shows by itself.
- [ ] **Breathing:** while unseen notifications remain, the same peek view reappears every **30 seconds**, for up to **10 minutes** (both adjustable). It stops as soon as you turn the screen on, open or dismiss the notification, or the time runs out. Like Motorola.
- [ ] **Touch and hold an icon:** that app's newest notification appears above the icons (app, title, text) while your finger stays down. Other icons dim. Moving onto another icon switches to it.
- [ ] **Slide up while holding:** opens the notification. If the phone is locked with a PIN or fingerprint, you unlock first, then it opens, the same path as tapping a notification on the lock screen.
- [ ] **Slide down while holding:** dismisses the notification (only ones you could swipe away normally).
- [ ] **Let go without sliding:** back to the clock and icons; the pulse times out and the screen goes dark again.
- [ ] **Touch the clock (no icon):** nothing (no accidental wake-ups in a pocket). Double-tap and power still wake the phone as usual.
- [ ] **With always-on display also on:** Peek Display *is* the always-on screen. The clock, date, a "Charging · 80%" line while plugged in, and the icons stay up the whole time the always-on screen shows (the clock updates and the layout shifts a few pixels every minute). Any pulse (notification, tap, pick-up) keeps them up and makes them touchable; breathing is off since the icons are already showing. Fingerprint pulses get the stock screen, so the sensor and its prompts work. When the always-on display turns off (for example unplugged with "Only while charging"), it goes back to the pulse-only behaviour above.

## Privacy

- [ ] **Follows your lock-screen notification setting.** If it is "hide sensitive content", the held card shows the app name and "Contents hidden" until you unlock (the same redaction the lock screen uses). If it is "don't show notifications", Peek Display shows the clock only.
- [ ] **Silent and minimized notifications** (the ones stock AOD leaves out) don't trigger a peek or breathing.
- [ ] **Work profile notifications** follow the work profile's lock-screen setting.

## Triggers

- [ ] **New notification** (uses the stock "wake screen for notifications" pulse; Peek Display turns that on for you while it is on).
- [ ] **Breathing** (above).
- [ ] **Not included:** pick-up, tilt and hand-wave to wake. You skipped those earlier; say if you want them for Peek Display after all.

## How it is built

- A SystemUI component, `PeekDisplayController`, watches the doze state. When a pulse starts and Peek Display is on, it shows a small overlay window over the ambient display, drawn in Compose. The window holds the clock, date, icons and the held card.
- It reads unseen notifications from SystemUI's active-notifications list (the same list the AOD icons come from), with lock-screen redaction applied.
- **Open** goes through SystemUI's activity starter with "dismiss keyguard", like a lock-screen tap. **Dismiss** goes through the notification collection, like a swipe.
- **Breathing** re-requests a pulse on a timer while dozing, using the same pulse request the always-on schedule uses. It releases its wake lock between breaths, so battery cost is one 10-second dim pulse per interval.
- **While held:** the pulse is kept alive (as stock does while you touch a pulsing notification), so the screen doesn't time out under your finger.
- **Burn-in:** the clock and icons move a few pixels between breaths, like the AOD clock.

## Settings (Display > Always show time and info, the same page as the always-on options)

| Item | Key (table) | Default |
|---|---|---|
| Peek Display | `plait_peek_display` (Secure) | off |
| Breathing | `plait_peek_breathing` (Secure) | on |
| Breathing interval (seconds) | `plait_peek_breathing_interval` (Secure) | 30 |
| Stop breathing after (minutes) | `plait_peek_breathing_duration` (Secure) | 10 |

## Build order

1. **Peek view on pulse:** clock, date and icons instead of the notification card; the on/off switch.
2. **Touch and hold:** the held card, slide up to open (with unlock), slide down to dismiss, redaction.
3. **Breathing:** interval, duration, stop conditions.
4. **Review and device test** on the Pixel 8 Pro.

Comments:
