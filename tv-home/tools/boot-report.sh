#!/bin/sh
# After a reboot, reads the TV's event log and prints the boot timeline in seconds since the kernel started:
# Android ready, the TV's own launcher on screen, couch-tv's process and its first frame.
#   SERIAL=<tv-ip>:<port> sh tv-home/tools/boot-report.sh
# Run it soon after the reboot (the event log is a ring buffer). ADB over Wi-Fi does not survive a reboot on the
# yes box: switch Wireless debugging on again first.
set -eu
S=${SERIAL:?set SERIAL to the adb serial of the TV}
PKG=app.couchtv.launcher
ev=$(adb -s "$S" logcat -d -b events -v monotonic | tr -d '\r')
mainlog=$(adb -s "$S" logcat -d -v monotonic | tr -d '\r')
first() { echo "$ev" | grep -m1 -E "$1" | awk '{print $1}'; }
dur() { echo "$ev" | grep -m1 -E "$1" | sed -E 's/.*,([0-9]+)\]$/\1/'; }
up=$(adb -s "$S" shell cat /proc/uptime | awk '{print $1}')
echo "| boot event | s since kernel start |"
echo "|---|---|"
echo "| zygote started (boot_progress_start) | $(first 'boot_progress_start') |"
echo "| system services ready (boot_progress_ams_ready) | $(first 'boot_progress_ams_ready') |"
echo "| screen on (boot_progress_enable_screen) | $(first 'boot_progress_enable_screen') |"
echo "| boot completed (sf_stop_bootanim / boot anim off) | $(first 'sf_stop_bootanim|wm_boot_animation_done') |"
echo "| TV's own launcher first frame | $(first "wm_activity_launch_time.*com.google.android.tvlauncher") ($(dur "wm_activity_launch_time.*com.google.android.tvlauncher") ms launch) |"
echo "| couch-tv process start | $(first "am_proc_start.*,$PKG,") |"
echo "| couch-tv first frame | $(first "wm_activity_launch_time.*$PKG/") ($(dur "wm_activity_launch_time.*$PKG/") ms launch) |"
echo "| couch-tv home settled (CrashGuard 20 s) | $(echo "$mainlog" | grep -m1 -E 'couchtv' | awk '{print $1}') (first couchtv log line) |"
echo "| WebView process started by couch-tv | $(echo "$ev" | grep -c "SandboxedProcessService.*{$PKG") times |"
echo "| uptime when read | $up |"
