#!/usr/bin/env bash
# Logs the app's memory over time to spot slow leaks (see #35).
#
# Before each sample it forces a GC (debuggable builds only: debug/preview), so the Java heap
# column is the *live* heap. A live heap that keeps rising across hours points to a leak; a
# sawtooth that returns to the same floor is normal.
#
# Usage: tools/memlog.sh <adb-serial> [package] [interval-seconds] [csv]
#   tools/memlog.sh 100.82.136.23:40647
#   tools/memlog.sh emulator-5554 dev.acamol.qbit 300
set -u

SERIAL="${1:?usage: memlog.sh <adb-serial> [package] [interval-seconds] [csv]}"
PKG="${2:-dev.acamol.qbit.preview}"
INTERVAL="${3:-900}"
CSV="${4:-memlog-$(date +%Y%m%d-%H%M).csv}"
ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"

adb_() { "$ADB" -s "$SERIAL" "$@"; }

[ -f "$CSV" ] || echo "time,pid,uptime,java_heap_kb,native_heap_kb,total_pss_kb,activities,views,app_contexts" >"$CSV"
echo "Logging $PKG on $SERIAL every ${INTERVAL}s to $CSV (Ctrl-C to stop)"

while true; do
    now=$(date '+%Y-%m-%d %H:%M:%S')
    # Wireless debugging drops now and then; reconnect host:port serials.
    if ! adb_ get-state >/dev/null 2>&1 && [[ "$SERIAL" == *:* ]]; then
        "$ADB" connect "$SERIAL" >/dev/null 2>&1
    fi
    pid=$(adb_ shell pidof "$PKG" 2>/dev/null | tr -d '\r')
    if [ -z "$pid" ]; then
        echo "$now,,,,,,,," | tee -a "$CSV"
    else
        adb_ shell run-as "$PKG" kill -10 "$pid" >/dev/null 2>&1 # SIGUSR1 = force GC
        sleep 5
        uptime=$(adb_ shell ps -o ETIME= -p "$pid" | tr -d ' \r\n')
        adb_ shell dumpsys meminfo "$PKG" | tr -d '\r' | awk -v t="$now" -v p="$pid" -v u="$uptime" '
            /Java Heap:/   { java = $3 }
            /Native Heap:/ && !nat && NF <= 4 { nat = $3 }
            /TOTAL PSS:/   { pss = $3 }
            /Activities:/  { act = $4; ctx = $2 }
            /^ *Views:/    { views = $2 }
            END { printf "%s,%s,%s,%s,%s,%s,%s,%s,%s\n", t, p, u, java, nat, pss, act, views, ctx }
        ' | tee -a "$CSV"
    fi
    sleep "$INTERVAL"
done
