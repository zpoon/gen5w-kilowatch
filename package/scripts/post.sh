#!/system/bin/sh
# NEMESIS postinstall: start Kilowatch's reader so an update takes effect without a reboot.
export PATH=/data/nemesis/bin:/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin
( sleep 10; am startservice -n com.nemesis.kilowatch/.Monitor >/dev/null 2>&1 ) &
echo "kilowatch installed: open Kilowatch from NEMESIS Manager's home grid"
exit 0
